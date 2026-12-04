package org.dromara.system.service;

/**
 * sys_oss 孤儿行清理服务。
 *
 * @author heron
 */
public interface ISysOssCleanupService {

    /**
     * 执行一轮清理。
     *
     * <p>只把对象键 HEAD 的 404 / NoSuchKey 视为缺失；存储不可达、403、5xx、
     * 桶不存在等情况一律跳过，不删任何元数据。</p>
     *
     * @return 本轮统计
     */
    CleanupReport runOnce();

    /**
     * 一轮清理的统计结果。
     */
    record CleanupReport(
        boolean skipped,
        long scanned,
        long exists,
        long marked,
        long cleared,
        long withinGrace,
        long wouldDelete,
        long deleted,
        long referenced,
        long excluded,
        long invalid,
        long unknownService,
        long unavailableService,
        long errors,
        long durationMs
    ) {

        /**
         * 未拿到分布式锁时的空报表。
         *
         * @param durationMs 本轮耗时
         * @return 跳过的报表
         */
        public static CleanupReport skipped(long durationMs) {
            return new CleanupReport(true, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, durationMs);
        }
    }
}
