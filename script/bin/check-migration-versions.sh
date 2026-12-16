#!/usr/bin/env bash
# Flyway 迁移守卫：合并前检查迁移脚本，不跑 mvn，秒级返回。
#
# 用法：
#   script/bin/check-migration-versions.sh              # 与 origin/main 比对（默认）
#   script/bin/check-migration-versions.sh origin/dev   # 指定比对基线
#
# 检查四件事（任一不通过即非零退出）：
#   1. 工作区内部版本号重复
#   2. 本分支新增的版本号在基线上已被别的脚本占用
#   3. 基线上已存在的脚本被改写（校验和会变，已执行该迁移的库启动即失败）
#   4. 本分支新增的脚本没按 17 位时间戳命名（V46~V65 是历史迁移，已在基线，不受影响）
set -euo pipefail
cd "$(dirname "$0")/../.."

BASE="${1:-origin/main}"
DIR="ruoyi-admin/src/main/resources/db/migration"

if ! git rev-parse --verify --quiet "$BASE" >/dev/null; then
  echo "迁移检查：基线 '$BASE' 不存在，先 git fetch。" >&2
  exit 1
fi

if [ ! -d "$DIR" ]; then
  echo "迁移检查：找不到 $DIR" >&2
  exit 1
fi

fail=0
tmp_work=$(mktemp)
tmp_base=$(mktemp)
trap 'rm -f "$tmp_work" "$tmp_base"' EXIT

# 形如 V51__x.sql / V20261125033827521__x.sql -> "版本号<TAB>文件名"；基线没有迁移目录时为空，不算失败
collect() {
  { grep -oE '^V[0-9]+__[^/]+\.sql$' || true; } | sed -E 's/^V([0-9]+)__(.*)$/\1\tV\1__\2/' | sort -k1,1n -k2,2
}

ls -1 "$DIR" | collect > "$tmp_work"
git ls-tree --name-only "$BASE" "$DIR/" | sed 's#.*/##' | collect > "$tmp_base"

# 1. 工作区内部重复
dups=$(awk -F'\t' '{c[$1]++; n[$1]=n[$1]" "$2} END {for (v in c) if (c[v]>1) print v" ->"n[v]}' "$tmp_work")
if [ -n "$dups" ]; then
  echo "✗ 同一分支内版本号重复：" >&2
  echo "$dups" | sed 's/^/    V/; s/ ->/ :/' >&2
  fail=1
fi

# 2. 与基线撞号：版本号在基线已存在，但脚本名不同
collision=$(awk -F'\t' '
  NR==FNR { base[$1]=$2; next }
  ($1 in base) && (base[$1] != $2) { print $1"\t"base[$1]"\t"$2 }
' "$tmp_base" "$tmp_work")
if [ -n "$collision" ]; then
  echo "✗ 版本号已被基线占用（$BASE）：" >&2
  echo "$collision" | awk -F'\t' '{printf "    V%s：基线是 %s，本分支是 %s\n", $1, $2, $3}' >&2
  echo "  处置：给本分支的新脚本换一个未占用的版本号（17 位 UTC 时间戳 VyyyyMMddHHmmssSSS__xxx.sql）。" >&2
  fail=1
fi

# 3. 已应用脚本被改写
rewritten=""
while IFS= read -r f; do
  base_blob=$(git rev-parse --verify --quiet "$BASE:$DIR/$f" 2>/dev/null || true)
  [ -z "$base_blob" ] && continue          # 基线没有：本分支新增，跳过
  [ -f "$DIR/$f" ] || continue             # 本分支删了，由评审处理
  work_blob=$(git hash-object "$DIR/$f")
  [ "$base_blob" = "$work_blob" ] || rewritten="$rewritten    $f"$'\n'
done < <(git ls-tree --name-only "$BASE" "$DIR/" | sed 's#.*/##')
if [ -n "$rewritten" ]; then
  echo "✗ 基线已有的迁移脚本在本分支被改写（checksum 会变，已执行过的库启动即失败）：" >&2
  printf '%s' "$rewritten" >&2
  echo "  处置：不要改已合入的迁移；新增一个迁移脚本做增量变更。" >&2
  fail=1
fi

# 4. 新增脚本命名：必须是 V<17 位>__<描述>.sql；V46~V65 是 CLAUDE.md 写明保留原名的历史迁移
misnamed=""
while IFS= read -r f; do
  grep -qF "$f" "$tmp_base" && continue     # 基线已有：历史命名不追究
  if [[ "$f" =~ ^V[0-9]{17}__.+\.sql$ ]] || [[ "$f" =~ ^V(4[6-9]|5[0-9]|6[0-5])__.+\.sql$ ]]; then
    continue
  fi
  misnamed="$misnamed    $f"$'\n'
done < <(cut -f2 "$tmp_work")
if [ -n "$misnamed" ]; then
  echo "✗ 本分支新增的迁移脚本没按 17 位时间戳命名：" >&2
  printf '%s' "$misnamed" >&2
  fail=1
fi

if [ "$fail" -eq 0 ]; then
  echo "迁移检查通过：$DIR 与 $BASE 无版本号冲突（$(wc -l < "$tmp_work" | tr -d ' ') 个脚本）。"
fi
exit "$fail"
