package org.dromara.system.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * sys_oss 孤儿行清理配置。
 *
 * <p>默认关闭，先用 dry-run 观察一轮报表，再开启真删。</p>
 *
 * @author heron
 */
@Data
@ConfigurationProperties(prefix = "system.oss.cleanup")
public class SysOssCleanupProperties {

    /**
     * 是否启用定时清理。
     */
    private boolean enabled = false;

    /**
     * 调度间隔（小时）。
     */
    private int intervalHours = 24;

    /**
     * 应用启动后首次执行的延迟（分钟）。
     */
    private int initialDelayMinutes = 10;

    /**
     * 对象缺失后保留多少天再删除元数据。
     */
    private int graceDays = 30;

    /**
     * 只扫描创建超过多少小时的行，避开“先传对象、后插行”的空窗。
     */
    private int minAgeHours = 24;

    /**
     * 单批扫描行数。
     */
    private int batchSize = 200;

    /**
     * 单轮最多扫描行数。
     */
    private int maxPerRun = 5000;

    /**
     * true 只标记和统计，不删除元数据。
     */
    private boolean dryRun = true;

    /**
     * 不参与清理的对象键前缀，默认排除 heron 定稿视频，交给 15 天保留策略处理。
     */
    private List<String> excludeKeyPrefixes = new ArrayList<>(List.of("videos/"));
}
