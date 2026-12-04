# 对象存储统一切本地 MinIO（WSL2 + nginx + Cloudflare）与 sys_oss 孤儿行定期清理

> 2026-12-04 · 状态：基础设施与配置已实施（nginx + MinIO + 桶 + Cloudflare + 两库 `sys_oss_config` + yml + 域名协议修复）；清理任务已实现并通过单测，dev/prod 已切真删、test 保持 dry-run · 影响面：`sys_oss` / `sys_oss_config` / `/docker/prod/docker-compose.yml` / `/docker/nginx/conf/nginx.conf` / Cloudflare Tunnel
>
> 承接 [Heron 实施设计 7.8 七牛接入](2026-11-03-heron-implementation-design.md)（R23 默认配置键、R24 桶内遗留对象）

## 0. 一句话

WSL2 里把现成的 `nginx-web` 和 `minio` 两个容器起起来：Cloudflare 统一进 nginx 的 80，nginx 按 Host 分流——`heronaigc.top` 走原站点，`oss.heronaigc.top` 反代 MinIO 9000；开发/测试/生产各用一个桶；清理任务只认对象键 HEAD，缺失满 30 天才删。

## 0.1 已执行（2026-12-04）

- `docker compose -f /docker/prod/docker-compose.yml --env-file .env up -d nginx-web minio`：`nginx:1.31.1` 与 `pgsty/minio:RELEASE.2026-04-17` 均启动，`restart` 状态 Up。
- `http://127.0.0.1/` → 200（WSL 与 Windows 侧一致）；`https://heronaigc.top` 经 Cloudflare → 200，站点恢复。
- `http://127.0.0.1:9000/minio/health/live` → 200（Windows 侧同样 200，portproxy/WSL 转发可用）。
- MinIO 凭据用 `/docker/prod/.env` 验证通过，`mc ls` 可见 `aigc` / `aigc-test`，历史数据未动。
- 新建 `heron-dev` / `heron-prod`，均 `mc anonymous set download`。
- `/docker/nginx/conf/nginx.conf` 追加 `oss.heronaigc.top` server 块（备份 `nginx.conf.bak-<时间戳>`），`nginx -t` 通过并 `reload`；带 Host 头访问测试对象返回 200，探针对象已删。
- Cloudflare 已加 `oss.heronaigc.top → http://localhost:80`；公网读取测试对象返回 200（本机 DNS 还留着 NXDOMAIN 缓存，1.1.1.1 与 DoH 已生效）。
- **两库已切 MinIO**：`heron_dev` → `heron-dev`、`heron_prod` → `heron-prod`；`endpoint=127.0.0.1:9000`、`domain_url=https://oss.heronaigc.top`、`is_https=N`、`access_policy=2`、`region=us-east-1`、`prefix=''`，minio 行是唯一 `status=Y`；AK/SK 取 `/docker/prod/.env` 的 root 凭据。
- **缓存已清**：Redis db0/db1 的 `global:sys_oss:default_config` 已删，`sys_oss_config*` 缓存键剩余 0。
- **凭据校验**：两库 `access_key` / `secret_key` 的 SHA-256 与 `/docker/prod/.env` 的 root 凭据一致（未打印明文）。
- **yml 已切**：`application-dev/local/test/prod.yml` 的 `heron.production.oss-config-key` 均为 `minio`（prod 为显式新增）。
- **域名协议已修**：`BucketUrlUtil.normalizeBaseUrl` + 路径风格重载；`OssClientConfig.getDomainUrl()` / `getBucketUrl()` 保留域名显式协议，endpoint 仍按 `is_https`；`OssFunctionTest` 7 个用例通过。
- **链路复验**：用 root 凭据写入 `heron-dev/_probe/db-switch.txt`，公网 `https://oss.heronaigc.top/heron-dev/_probe/db-switch.txt` 返回 200 且内容正确，探针已删。
- **仓库版 nginx 已同步**：`script/docker/prod/nginx/conf/nginx.conf` 与 `script/docker/dev/nginx/conf/nginx.conf` 都补了 `minio_server` upstream 和 `oss.heronaigc.top` server 块，`nginx -t` 均通过；下次部署不会再覆盖掉公网对象入口。
- **清理任务已实现**：`OssClient.exists`、`SysOssCleanupProperties`、`SysOssCleanupConfiguration`、`SysOssOrphanCleanupRunner`、`ISysOssCleanupService` / `SysOssCleanupServiceImpl`、heron 的 `TrendVideoOssReferenceGuard` 均已落地；全局默认关闭、`dry-run=false`，`application-dev.yml` 与 `application-prod.yml` 均开启真删，`application-test.yml` 开启但保留 `dry-run=true`。
- **清理单测已绿**：`SysOssCleanupServiceTest` 6 个用例 + `SysOssOrphanCleanupRunnerTest` 3 个用例 + 原 `SysOssRegistrationTest` 6 个用例全部通过；`ruoyi-common-oss` 原 7 个用例通过。
- **应用已重启验收**：用新 `heron.jar` 以 dev profile 启动（8085），日志出现 `sys_oss 孤儿清理已启用：initialDelay=1min interval=1440min dryRun=false graceDays=30`；首轮真删模式报表 `scanned=0 ... errors=0`（`heron_dev.sys_oss` 当前为空），说明 Spring 装配、调度、数据库扫描链路均正常。本次为尽快验收用 CLI 把 `initial-delay-minutes` 临时覆盖为 1，`application.yml` 默认仍是 10。
- **启动阻塞顺手修复**：`RunMetrics` 有两个构造器但未标 `@Autowired`，新 jar 启动时报 `No default constructor found`；已在公开构造器补注解，重新打包后启动成功。
- 待办：观察后续真删报表；test 环境如需真删再单独去掉 `dry-run: true`。
## 1. 现状（已核实，不是推断）

| 事实 | 证据 |
| --- | --- |
| OSS 只认 `sys_oss_config` 一行配置，provider 与代码无关 | `OssFactory.instance(configKey)`；`OssClientConfig.formProperties` |
| `heron_dev` 与 `heron_prod` 的默认配置都是七牛（`status=Y`），minio 行仍是脚手架值（桶 `ruoyi`、`127.0.0.1:9000`、`access_policy=1`） | 两库 `sys_oss_config` 实查，配置完全一致 |
| **两库 `sys_oss` 都是 0 行** | `SELECT service,COUNT(*) FROM sys_oss GROUP BY service` 无结果 |
| 没有 ossId 引用 | `heron_prod.sys_user.avatar` 非空 0；`heron_prod` 无 `heron_trend_video` 表；`heron_dev` 无记录 |
| MinIO 数据目录里已有真实数据 | `/docker/minio/data`：`aigc` 415M / 254 个文件，`aigc-test` 6.0G / 24 个文件，`.minio.sys` 存在 |
| 生产 compose 已定义 nginx 与 MinIO（执行前都没在跑） | `/docker/prod/docker-compose.yml`：`nginx-web`（80/443，host network）、`minio`（9000/9001，挂 `/docker/minio/data`）；现已启动 |
| nginx 配置已存在且很完整 | `/docker/nginx/conf/nginx.conf`：`upstream server 127.0.0.1:8085`、`/prod-api/`、`/minio/ → 127.0.0.1:9000`、`/download/`、令牌脱敏日志 |
| Cloudflare Tunnel 是 Windows 服务、token 托管，统一指向 nginx 80 | `http://127.0.0.1:20241/config`：`heronaigc.top → http://127.0.0.1:80`，兜底 404 |
| 执行前 80 端口无人监听 | 当时 Windows `Get-NetTCPConnection` 无 80，WSL 也没有 nginx；现已由 `nginx-web` 接管 |
| Windows 有 portproxy 指向 WSL | `netsh interface portproxy`：81/3306/6379/9000/9001/2222 → `172.27.108.195`（WSL 当前 IP，重启会变） |
| 磁盘充足 | `/docker` 所在文件系统 1TB，已用 32G，可用 924G |
| 本地已有镜像 | `nginx:1.31.1`、`nginx:1.23.4`、`minio/minio:RELEASE.2025-04-22T22-12-26Z`；`pgsty/minio` 尚未拉取 |

## 2. 目标 / 非目标

**目标**

1. 起 WSL2 里的 nginx 与 MinIO，Cloudflare 所有域名统一进 nginx 80，按 Host 分流。
2. 开发/测试、生产各用一个 MinIO 桶，复用同一个实例与数据盘；已有 `aigc` / `aigc-test` 不动。
3. `sys_oss_config` 切到 MinIO，公网链接是 `https://oss.heronaigc.top/<桶>/<key>`。
4. 新增定时清理：对象键 HEAD 缺失 → 标记 → 满 30 天删行 + 清缓存；存储不可达绝不判缺失。

**非目标**

- 不重写 OSS 客户端，不引入第二套存储抽象。
- 不做「桶里有、表里没有」的反向对账。
- 不动 heron 定稿产物 15 天保留策略。
- 不加管理端「立即清理」入口，不新增权限点。
- 不改 `sys_oss` 表结构；标记写 `ext1`。
- 不启用 SnailJob 调度（本机 17888 / 18888 未启动）。

## 3. 方案 A：MinIO + nginx 统一入口

### A1 拓扑

```text
Windows 11
├─ cloudflared（Windows 服务，token 托管）
│   ├─ heronaigc.top      → http://127.0.0.1:80
│   └─ oss.heronaigc.top  → http://127.0.0.1:80   ← 新增一条
└─ WSL2 Ubuntu-22.04
    ├─ nginx-web（容器，host network，listen 80）
    │   ├─ heronaigc.top      → SPA + /prod-api/ → 127.0.0.1:8085
    │   ├─ heronaigc.top/minio/ → 127.0.0.1:9000（原有，保留）
    │   └─ oss.heronaigc.top  → 127.0.0.1:9000   ← 新增 server 块
    └─ minio（容器，host network，9000/9001，/docker/minio/data）
        ├─ bucket heron-dev    开发 + 测试
        ├─ bucket heron-prod   生产
        ├─ bucket aigc         历史数据，415M，不动
        └─ bucket aigc-test    历史数据，6.0G，不动
```

统一端口就是 nginx 的 **80**：Cloudflare 现有 `heronaigc.top → 127.0.0.1:80` 不用改，只加 `oss` 一条主机名。不需要另起 3000；如果确实想用 3000，把 nginx 两个 server 块的 `listen 80` 改成 `listen 3000`、Cloudflare 两条 ingress 指到 3000 即可，功能等价。

### A2 启动方式（复用现有 prod compose，不新建栈）

`/docker/prod/docker-compose.yml` 里 `nginx-web` 与 `minio` 已经写好了（host network、端口、挂载都对），只启动这两个服务：

```bash
cd /docker/prod
docker compose --env-file .env up -d nginx-web minio
docker ps --filter name=nginx-web --filter name=minio
```

- 镜像：`nginx:1.31.1` 本地已有；`pgsty/minio:RELEASE.2026-04-17...` 本地没有，拉不下来就把 image 换成已有的 `minio/minio:RELEASE.2025-04-22T22-12-26Z`（数据格式兼容）。
- MinIO 凭据来自 `/docker/prod/.env` 的 `MINIO_ROOT_USER` / `MINIO_ROOT_PASSWORD`。**不要清 `/docker/minio/data`**：里面有 6.4G 历史对象。启动后先验证凭据：
  ```bash
  mc alias set local http://127.0.0.1:9000 "$MINIO_ROOT_USER" "$MINIO_ROOT_PASSWORD"
  mc ls local
  ```
  失败就先试仓库旧 compose 里的 `ruoyi / ruoyi123`；仍失败就停下来排查，不要重建数据目录。
- Windows 重启后 WSL 不会自启。加一个开机计划任务：
  ```powershell
  wsl.exe -d Ubuntu-22.04 -u root -e sh -lc "cd /docker/prod && docker compose --env-file .env up -d nginx-web minio"
  ```
- Cloudflare 不动本地文件，Dashboard 里改（见 A4）。

### A3 桶与权限

新建两个桶，历史桶保留：

```bash
mc mb -p local/heron-dev local/heron-prod
mc anonymous set download local/heron-dev
mc anonymous set download local/heron-prod
```

- 公有只读 = 匿名 GET；写入仍需凭证。真正的开关是桶策略，`access_policy` 只是应用侧「是否签名」的标志，两边必须一起设。
- 如果以后要收紧，按桶建用户/策略，dev 凭证不能删生产对象；共享实例建议做，首轮可先复用 root。
- `aigc` / `aigc-test` **不要动**：它们不属于 heron 的 `sys_oss`，可能是别的项目在用。

### A4 nginx 与 Cloudflare

先在 `/docker/nginx/conf/nginx.conf` 末尾、`http {}` 内加一个 server 块（改前备份 `nginx.conf.bak-$(date +%Y%m%d%H%M%S)`）：

```nginx
server {
    listen 80;
    server_name oss.heronaigc.top;

    # 大文件上传/下载
    client_max_body_size 4096m;

    proxy_http_version 1.1;
    proxy_set_header Host $host;
    proxy_set_header X-Real-IP $remote_addr;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    proxy_set_header X-Forwarded-Proto $scheme;
    proxy_set_header Connection "";

    proxy_connect_timeout 10s;
    proxy_send_timeout 600s;
    proxy_read_timeout 600s;

    # 视频 Range、MinIO 自身 ETag 都要原样透传
    proxy_buffering off;
    proxy_request_buffering off;
    gzip off;

    add_header Access-Control-Allow-Origin * always;
    add_header Access-Control-Allow-Methods "GET,HEAD,OPTIONS" always;
    add_header Access-Control-Allow-Headers "Origin, X-Requested-With, Authorization, Content-Type, Accept, Range" always;
    add_header Access-Control-Expose-Headers "Content-Length, Content-Range, ETag, Content-Disposition, Last-Modified" always;

    location / {
        proxy_pass http://127.0.0.1:9000;
    }
}
```

然后：

```bash
docker exec nginx-web nginx -t
docker exec nginx-web nginx -s reload
```

Cloudflare Dashboard（token 托管，不改本地文件）：Zero Trust → Networks → Tunnels → 你的 tunnel → Public Hostname：

- 新增 `oss`，Domain `heronaigc.top`，Service `HTTP` → `localhost:80`；
- 原有 `heronaigc.top → localhost:80` 保持不变。

统一入口后：`https://heronaigc.top` 是站点，`https://oss.heronaigc.top/heron-prod/...` 是对象。**不需要再给 MinIO 单独暴露 9000/9001**；控制台只在本机开。

两个链路要分清：

- **服务端读写**（上传、下载、删除、HEAD）走 `endpoint=127.0.0.1:9000`，容器/本机内网，不经过 Cloudflare；
- **浏览器读**（预览、复制链接）走 `domain_url=https://oss.heronaigc.top`，Cloudflare → nginx 80 → MinIO 9000。

### A5 `sys_oss_config` 切 MinIO（已执行 2026-12-04）

开发/测试库（`heron_dev`）：

```sql
UPDATE sys_oss_config
SET access_key = '<MINIO_ROOT_USER>',
    secret_key = '<MINIO_ROOT_PASSWORD>',
    bucket_name = 'heron-dev',
    endpoint = '127.0.0.1:9000',
    domain_url = 'https://oss.heronaigc.top',
    is_https = 'N',
    region = 'us-east-1',
    access_policy = '2',
    status = 'N',
    remark = 'WSL2 MinIO（开发+测试）'
WHERE config_key = 'minio';

UPDATE sys_oss_config SET status = 'N';
UPDATE sys_oss_config SET status = 'Y' WHERE config_key = 'minio';
```

生产库（`heron_prod`）同样执行，只把 `bucket_name` 换成 `heron-prod`、`remark` 换成生产。

> 实际执行：两库均按上述字段更新，`prefix` 显式置空；AK/SK 从 `/docker/prod/.env` 读取，未写入仓库。改完已删除 Redis db0/db1 的 `global:sys_oss:default_config` 与 `sys_oss_config*` 缓存键。

- `sys_oss_config` 的 AK/SK 是明文存储，直接 SQL 可以；不需要走加密工具。
- `access_policy='2'`（代码里是 `PUBLIC_READ`，库注释「2=custom」是错的）只让应用不再签 120 秒临时链接；匿名读靠 A3 的 `mc anonymous set download`。
- 默认键缓存在 Redis `global:sys_oss:default_config`；改完重启应用，或在 OSS 配置页点一次「设为默认」。
- `heron.production.oss-config-key` 在 `application-dev/local/test.yml` 里从 `qiniu` 改 `minio`；`application-prod.yml` 原来没有这一项，显式加 `minio`。

### A6 `domain_url` 协议的小改（已实现）

现在 `OssClientConfig.getDomainUrl()` 和 `getBucketUrl()` 都用 `is_https` 重写协议。内网端点必须是 `http`（MinIO 没启 TLS），而公网域名是 `https`（Cloudflare 终止 TLS），`is_https='N'` 会把链接拼成 `http://oss.heronaigc.top/...`，在 https 后台里被浏览器当混合内容拦掉。

改法（已落地）：

1. `getDomainUrl()`：`domain_url` 以 `http://` / `https://` 开头时保留原协议；没有协议才按 `is_https` 补。
2. `getBucketUrl()`：路径风格下，有自定义域名就用域名（保留其显式协议），没有域名则用 `getEndpointUrl()`（仍由 `is_https` 决定）；站点风格行为不变。
3. `BucketUrlUtil` 增加 `normalizeBaseUrl(boolean, String)` 与 `getPathStyleBucketUrl(String baseWithProtocol, String bucket)`；原来的 `getPathStyleBucketUrl(boolean, ...)` 保留给旧调用。
4. 单测覆盖：内网 http + 域名 https、域名无协议 + `is_https=Y/N`，以及原有用例全绿（`OssFunctionTest` 7 个）。

### A7 七牛怎么处理（两库都没有引用）

实测 `heron_dev` / `heron_prod` 的 `sys_oss` 都是 0 行，也没有 `sys_user.avatar` / `heron_trend_video.oss_id` 指向 ossId。所以：

- **没有行要改，也没有 URL 要重写**；切默认后新上传直接进 MinIO。
- 七牛桶里如果还有裸对象（历史测试件、R24 提到的占位件），应用已经无法引用它们。两种处理：
  1. **不动**：确认桶大小/对象数后直接放弃，等欠费回收；
  2. **归档**：用七牛 AK/SK 把桶复制到 MinIO 的 `qiniu-legacy` 桶，只做备份、不接应用：
     ```bash
     rclone copy qiniu:<bucket> minio:qiniu-legacy --s3-chunk-size 64M --transfers 4 --progress
     ```
- 之前计划的「按 `sys_oss` 键清单迁移 + `UPDATE service/url`」在这里不需要执行；如果后续某个环境补了七牛行，再按老方案处理。

### A8 回滚

- nginx：恢复 `nginx.conf` 备份、`nginx -s reload`；删掉 Cloudflare 的 `oss` 主机名。
- 存储：`sys_oss_config` 把 qiniu 置回 `status='Y'`、minio 置 `N`，yml 改回 `qiniu`，重启。
- MinIO 容器停掉不影响七牛对象；`/docker/minio/data` 不动。

## 4. 方案 B：sys_oss 孤儿行清理

### B1 「不存在」怎么定义

不拿 `sys_oss.url` 发 HTTP 判断：公有读下虽然能直接访问，但 host 会变；私有桶裸 URL 还会 403。判定只认 **`service`（配置键）+ `file_name`（对象键）** 的 HEAD 结果；`url` 只进报表。

### B2 算法

```text
run(dryRun):
  if !enabled: return
  if !Redis.setObjectIfAbsent("global:sys_oss:cleanup:lock", runId, 2h): return
  try:
    cursor = 0; stats = new Stats()
    while stats.scanned < maxPerRun:
      rows = SELECT oss_id, service, file_name, url, create_time, ext1
             FROM sys_oss
             WHERE oss_id > cursor AND create_time < now - minAge
             ORDER BY oss_id LIMIT batchSize
      if rows.empty: break
      cursor = rows.last.ossId

      for (service, group) in rows.groupBy(service):
        client = OssFactory.instance(service)
          catch 配置不存在 -> stats.unknownService += group.size; continue
        if !probe(client):                       // 随机 key 期望 404；其它结果 = 不可用
          stats.unavailableService += group.size; continue
        for row in group:
          stats.scanned++
          if blank(row.fileName): stats.invalid += 1; continue
          if excludedPrefix(row.fileName): stats.excluded += 1; continue
          if referenced(row.ossId): stats.referenced += 1; continue
          exists = head(client, row.fileName)    // 404=false；其它异常 throw -> 中止本轮
          if exists: clearMissingMark(row); stats.exists += 1; continue
          if row.missingSince == null:
            markMissing(row, now); stats.marked += 1; continue
          if now - row.missingSince < graceDays:
            stats.withinGrace += 1; continue
          if dryRun: stats.wouldDelete += 1; continue
          DELETE FROM sys_oss WHERE oss_id = row.ossId
          CacheUtils.evict("sys_oss#30d", row.ossId)
          stats.deleted += 1
  finally: Redis.delete("global:sys_oss:cleanup:lock")
```

每个环境只扫自己库、只 HEAD 自己桶，天然隔离。

### B3 安全规则（硬约束）

1. **只有 404 / NoSuchKey 算缺失**。403、5xx、超时、`NoSuchBucket` 都不算；`NoSuchBucket` 视为配置错误，整个配置跳过并告警。
2. **每个配置先探活**：随机 key 调 head，返回 404 说明链路通；其它结果整配置跳过，一行不动。
3. **单行异常不删**：HEAD 报错记 `errors`，连续错误超过 10 次停掉该配置，保留游标到下一轮。
4. **只扫老行**：`create_time < now - min-age-hours`，避开「先传对象、后插行」的空窗。
5. **被引用只报告不删**：`sys_user.avatar`、`heron_trend_video.oss_id`（SPI 由 heron 提供）。
6. **两阶段**：首次缺失只写标记；缺失满 30 天才删。任何一次 HEAD 命中就清标记。
7. **多实例互斥**：Redis `setObjectIfAbsent` + 2 小时 TTL。
8. **游标续扫**：`global:sys_oss:cleanup:cursor` 记录已处理的最大 `oss_id`，保留 7 天；单轮达到 `max-per-run` 时下一轮从游标继续，扫到表尾清除游标。
9. **删行必清缓存**：`CacheNames.SYS_OSS = "sys_oss#30d"`；现有 `deleteWithValidByIds` 没清，新链路补上。

### B4 标记格式（不改表）

`ext1` JSON 合并两个键，保留业务原字段：

```json
{"source":"userUpload","bizType":"avatar","ossMissingSince":"2026-12-04T10:00:00","ossMissingChecks":2}
```

- **实现说明**：为避免 `JsonUtils` 静态初始化依赖 Spring `JsonMapper`，清理服务直接注入 `JsonMapper`，用 `readValue(text, constructType(Dict.class))` 解析、`writeValueAsString` 回写；`Dict` 保留未知业务字段。
- `ext1` 不是合法 JSON 时不覆盖，计入 `invalid`；对象存在时尝试清标记失败也只记 `invalid`，不误删。
- 备选：Flyway 加 `missing_since datetime`（V66），SQL 好查但要改实体；本轮不推荐。

### B5 调度与配置

用 `scheduledExecutorService`（`ThreadPoolConfig` 提供，`ruoyi-system` 已依赖 `ruoyi-common-core`），与 `ProductionArtifactCleanupRunner` 同款 `scheduleWithFixedDelay`；不用 SnailJob。

```yaml
system:
  oss:
    cleanup:
      enabled: false
      interval-hours: 24
      initial-delay-minutes: 10
      grace-days: 30
      min-age-hours: 24
      batch-size: 200
      max-per-run: 5000
      dry-run: false
      exclude-key-prefixes:
        - "videos/"
```

### B6 与现有清理的边界

| 任务 | 范围 | 频率 | 动作 |
| --- | --- | --- | --- |
| 现有 `ProductionArtifactCleanupRunner` | `service=配置键` + `ext1.source=heron` + `videos/` | 1 小时 | 15 天后删缺失元数据 + 本地副本；对象仍在则抛错保护 |
| 新增 `SysOssOrphanCleanupRunner` | 各环境全表，排除 `videos/` | 24 小时 | 标记 → 缺失满 30 天 → 删行 + 清缓存 |

### B7 报表

```text
sys_oss 清理完成 dryRun=false scanned=1203 exists=1180 marked=6 deleted=3 withinGrace=2
referenced=4 unknownService=1 unavailableService=0 errors=0 excluded=7 durationMs=8421
```

## 5. 代码与部署改动清单

| # | 文件 | 改动 |
| --- | --- | --- |
| 5.1 | `ruoyi-common/ruoyi-common-oss/.../client/OssClient.java` | ✅ 新增 `boolean exists(String key)` |
| 5.2 | `.../client/AbstractOssClientImpl.java` | ✅ `s3AsyncClient.headObject` 实现；404 / `NoSuchKeyException` 返回 false；`NoSuchBucket` / 403 / 5xx 继续抛 |
| 5.3 | `.../config/OssClientConfig.java` + `.../util/BucketUrlUtil.java` | ✅ `domain_url` 自带协议优先；`getBucketUrl` 不再用 `is_https` 覆盖域名协议（A6） |
| 5.4 | `ruoyi-modules/ruoyi-system/.../config/SysOssCleanupProperties.java`（新） | ✅ `@ConfigurationProperties("system.oss.cleanup")`，默认关闭、`dry-run=false` |
| 5.5 | `.../config/SysOssCleanupConfiguration.java`（新） | ✅ `@EnableConfigurationProperties` + 构造 runner bean，复用 `scheduledExecutorService` |
| 5.6 | `.../runner/SysOssOrphanCleanupRunner.java`（新） | ✅ `@PostConstruct` 调度；`tick()` 捕获异常只 WARN；`enabled=false` 直接返回 |
| 5.7 | `ruoyi-api/.../system/api/OssReferenceGuard.java`（新） | ✅ `Set<Long> referenced(Collection<Long> ossIds)`；`SysOssCleanupServiceImpl` 注入 `List<OssReferenceGuard>` |
| 5.8 | `ruoyi-modules/ruoyi-heron/.../support/TrendVideoOssReferenceGuard.java`（新） | ✅ 查 `heron_trend_video.oss_id` 返回被引用集合；1146 表不存在时按空集处理 |
| 5.9 | `.../service/ISysOssCleanupService.java` + `impl/SysOssCleanupServiceImpl.java`（新） | ✅ 游标扫描、探活、HEAD、标记、删除、报表；内置 `sys_user.avatar` 检查 |
| 5.10 | `ruoyi-admin/src/main/resources/application.yml` | ✅ 追加 `system.oss.cleanup`（`enabled=false`、`grace-days=30`、`dry-run=false`）；dev/prod 开启真删、test 保留 dry-run |
| 5.11 | `script/docker/{prod,dev}/nginx/conf/nginx.conf`（部署文件） | ✅ 两份仓库配置都新增 `minio_server` upstream 与 `oss.heronaigc.top` server 块（A4）；实际部署副本 `/docker/nginx/conf/nginx.conf` 已单独改过 |
| 5.12 | `/docker/prod/docker-compose.yml`（部署文件） | 给 minio 加 `MINIO_SERVER_URL`；镜像不可拉时换本地 `minio/minio`；启动 nginx-web + minio |
| 5.13 | `application-dev/local/test.yml` | ✅ `oss-config-key: qiniu` → `minio`；`application-prod.yml` 增加 `minio` |
| 5.14 | 测试 | ✅ `OssFunctionTest` 覆盖域名协议；✅ `SysOssCleanupServiceTest`（6）、`SysOssOrphanCleanupRunnerTest`（3）、`SysOssRegistrationTest`（6）、common-oss 原 7 个用例全部通过 |

仓库里的 `script/docker/dev/docker-compose.yml` 已内置 nginx/minio 定义，部署时按 `/docker/prod` 的实际副本为准；后续同步一次，避免下次部署把 `MINIO_SERVER_URL` 覆盖掉。

## 6. 验证

### 6.1 nginx 与 MinIO

1. `docker compose -f /docker/prod/docker-compose.yml --env-file /docker/prod/.env up -d nginx-web minio`；两个容器 Up。
2. `curl -I http://127.0.0.1/` 返回 200（SPA）；`docker exec nginx-web nginx -t` 通过。
3. `mc alias set local http://127.0.0.1:9000 "$MINIO_ROOT_USER" "$MINIO_ROOT_PASSWORD"` 成功；`mc ls local` 能看到 `aigc` / `aigc-test`，数据量不变。
4. `mc mb local/heron-dev local/heron-prod`；`mc anonymous set download` 两个桶。
5. `curl -I -H 'Host: oss.heronaigc.top' http://127.0.0.1/heron-dev/` 返回 MinIO 的 404 XML（说明反代通）；上传一个测试对象后返回 200。
6. Cloudflare 加 `oss` 主机名后：`curl -I https://oss.heronaigc.top/heron-dev/<key>` 返回 200。
7. Windows 本机 `curl http://127.0.0.1:9000/minio/health/live` 返回 200（portproxy 或 WSL 转发）。

### 6.2 存储切换

1. 改 `sys_oss_config` + yml + 重启；`GET /resource/oss/list` 能拿到 MinIO 配置。
2. 管理端上传一张图：`mc ls -r local/heron-dev` 出现对象；列表预览 URL 是 `https://oss.heronaigc.top/heron-dev/...`，无登录浏览器能开，页面无混合内容告警。
3. 跑一条最短的 heron 定稿：对象落 `heron-dev/videos/...`，`sys_oss.service='minio'`，发布取回可读。

### 6.3 清理任务（真删模式）

代码级用例已覆盖下表全部判定；2026-12-04 首轮真实调度因两库 `sys_oss` 均为空返回 `scanned=0`，无异常。

| 用例 | 造数 | 期望 |
| --- | --- | --- |
| 对象存在 | 正常上传一行 | `exists`，不标记、不删 |
| 对象缺失、首次 | 复制行，`file_name` 改不存在键，`create_time` 31 天前 | `marked`，行还在 |
| 未满宽限 | `ossMissingSince` 改 29 天前 | `withinGrace`，不删 |
| 满宽限 | 改 31 天前 | 真跑时删除，缓存清掉 |
| 被引用 | 缺失行 ossId 写进 `sys_user.avatar` | `referenced`，只报告不删 |
| 配置不存在 | `service='ghost'` | `unknownService`，不删 |
| 存储宕机 | `docker stop minio` 后跑 | `unavailableService`，0 删除 |

### 6.4 回归

- `.\mvnw.cmd -pl ruoyi-modules/ruoyi-system -am test`
- `.\mvnw.cmd -pl ruoyi-modules/ruoyi-heron -am -Dtest='ProductionArtifact*Test,TrendLearnStorageTest,ArticleSandboxServiceTest' test`
- 手工：OSS 配置页新增/编辑/删除、上传头像、`sys_oss` 分页。

## 7. 风险

| 风险 | 影响 | 处置 |
| --- | --- | --- |
| 误清 `/docker/minio/data` | 6.4G 历史对象丢失 | 任何操作只 `up -d`，不 `down -v`、不删目录；改配置前备份 |
| MinIO root 凭据与旧数据不一致 | 起得来但登录/读写 401 | 先试 `.env`，再试旧 `ruoyi/ruoyi123`；都失败就停下排查，不重建 |
| nginx 80 与 Windows 端口冲突 | nginx 起不来 | 当前 Windows 80 无人监听；若被占，改 `listen 3000` + 改 Cloudflare |
| `domain_url` 协议被覆盖 | https 后台加载 http 图片被拦 | A6 的 15 行改动 + 单测 |
| 公有只读 + 公网域名 | 拿到 URL 即可读 | 桶里不放敏感件；URL 含 uuid；Cloudflare 可加 WAF/限速 |
| 单实例 + WSL2 | 三个环境同时失去对象存储 | 容器 `restart: unless-stopped` + 开机计划任务 + 健康监控 |
| WSL IP 变化 | portproxy 9000/9001 失效，Windows 侧连不上 | 优先靠 WSL localhost 转发；必须 portproxy 时开机刷新脚本 |
| 迁移认知偏差 | 以为要搬很多行，实际两库都是 0 行 | A7：只做可选归档，不改行 |
| 存储瞬时故障被误判 | 误删元数据 | 只认 404；探活 + 30 天宽限 + 引用保护 |
| 清理多实例并发 | 重复删除 | Redis 锁；删除幂等 |

## 8. 实施顺序（每步可停、可回滚）

1. ✅ **起 nginx + MinIO**：`nginx-web` / `minio` 已 Up，80 与 9000 均 200。
2. ✅ **建桶**：`heron-dev` / `heron-prod` 已建并公有只读；`aigc` / `aigc-test` 未动。
3. ✅ **nginx 加 `oss` server 块**：已备份、已 reload，Host 头访问对象 200。
4. ✅ **Cloudflare**：`oss` 主机名已加，公网对象读取 200（本机 DNS 缓存稍后自然过期）。
5. ✅ **配置切换**：两库 `sys_oss_config` 已切、四个 profile 的 yml 已切、Redis 缓存已清；应用重启后的上传/预览/下载/删除闭环待验收。
6. ✅ **代码小改**：`domain_url` 协议（5.3）已实现，单测通过；https 链接待应用启动后复验。
7. ✅ **客户端能力**：`OssClient.exists` 已实现；`common-oss` 原 7 个单测通过。
8. ✅ **清理服务**：扫描/探活/标记/删除 + 9 个单测已通过；`application-dev.yml` / `application-prod.yml` 已开启真删（`dry-run=false`），test 开启但保留 dry-run，首轮真实调度正常。
9. ✅ **开真删**：dev/prod 已切 `dry-run=false`，`grace-days` 保持 30；test 仍为 dry-run。
10. **七牛**：确认桶内容后放弃或归档到 `qiniu-legacy`；吊销密钥。

## 9. 决策记录

| # | 决策 | 落地 |
| --- | --- | --- |
| 1 | WSL2 启动 nginx，Cloudflare 统一走 nginx 80 | A2、A4；现有 prod compose 与 cloudflared 已指向 80 |
| 2 | MinIO 复用现有实例与数据盘 | `/docker/minio/data`；历史桶 `aigc` / `aigc-test` 不动 |
| 3 | 新桶 `heron-dev` / `heron-prod` | A3；开发+测试共桶 |
| 4 | 公网走 `oss.heronaigc.top`，桶公有只读 | A4、A5；`access_policy=2` + `mc anonymous set download` |
| 5 | 两库 `sys_oss` 都是 0 行，不做行迁移 | A7；七牛对象只做可选归档 |
| 6 | 缺失满 30 天再删 | `grace-days: 30` |
| 7 | 不加管理端「立即清理」接口 | 非目标；只保留定时 + 日志 |
| 8 | 内网端点 `127.0.0.1:9000`，公网域名 `https://oss.heronaigc.top` | 需 A6 小改 |

剩余待办：① 上传→预览→下载→删除闭环（prod 部署时同样验一遍）；② 七牛桶裸对象放弃还是归档到 `qiniu-legacy`；③ WSL 开机自启计划任务、`MINIO_SERVER_URL` 与 portproxy 刷新脚本；④ 观察 dev/prod 首条真实孤儿行从标记到满 30 天删除的完整过程。
