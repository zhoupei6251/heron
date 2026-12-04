package org.dromara.system.config;

import org.dromara.system.runner.SysOssOrphanCleanupRunner;
import org.dromara.system.service.ISysOssCleanupService;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ScheduledExecutorService;

/**
 * sys_oss 孤儿清理装配。
 *
 * @author heron
 */
@Configuration
@EnableConfigurationProperties(SysOssCleanupProperties.class)
public class SysOssCleanupConfiguration {

    /**
     * 注册清理调度器；是否真正调度由 system.oss.cleanup.enabled 决定。
     *
     * @param cleanupService 清理服务
     * @param properties     清理配置
     * @param scheduler      全局定时线程池
     * @return 清理调度器
     */
    @Bean
    public SysOssOrphanCleanupRunner sysOssOrphanCleanupRunner(
        ISysOssCleanupService cleanupService,
        SysOssCleanupProperties properties,
        @Qualifier("scheduledExecutorService") ScheduledExecutorService scheduler) {
        return new SysOssOrphanCleanupRunner(cleanupService, properties, scheduler);
    }
}
