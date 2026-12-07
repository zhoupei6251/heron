package org.dromara.heron.kernel.schedule;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 进程内定时任务的部署配置：只覆盖「跑多快、开不开」，不决定任务在哪、做什么。
 *
 * <p>默认值写在各自的注册调用点（{@code fixedDelay("news-source-collect", Duration.ofSeconds(30), ...)}），
 * 配置只在需要偏离默认值时出现，避免代码和 yml 各存一份默认值互相漂移。
 *
 * <pre>
 * heron:
 *   schedule:
 *     enabled: true                  # 总开关；false 时全部任务不注册，只在启动清单里标「未注册」
 *     tasks:
 *       run-recovery:
 *         interval: 5s               # 不写则用注册点的默认值
 *       news-source-collect:
 *         interval: 60s
 *       quality-repair:
 *         enabled: false             # 单任务关闭，启动清单里会留下原因
 * </pre>
 *
 * <p>任务名必须与 {@link HeronScheduleRegistry} 注册时用的名字逐字一致，否则覆盖不生效。
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "heron.schedule")
public class HeronScheduleProperties {

    /** 总开关：关闭后所有定时任务都不注册。 */
    private boolean enabled = true;

    /** 任务名 -> 覆盖项；没写的任务全部走代码默认值。 */
    private Map<String, Task> tasks = new LinkedHashMap<>();

    public Task task(String name) {
        return tasks.get(name);
    }

    @Getter
    @Setter
    public static class Task {

        /** 单任务开关；不写视为开启。 */
        private Boolean enabled;

        /** 固定延时任务的两拍间隔；不写用注册点默认值。 */
        private Duration interval;

        /** 首次执行前的等待；不写用注册点默认值。 */
        private Duration initialDelay;

        /** cron 任务表达式的覆盖；不写用注册点传入的表达式。 */
        private String cron;
    }
}
