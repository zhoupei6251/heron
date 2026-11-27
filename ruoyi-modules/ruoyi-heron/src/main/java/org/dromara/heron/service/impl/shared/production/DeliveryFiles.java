package org.dromara.heron.service.impl.shared.production;

import java.time.Duration;

/** 生产交付阶段共用的文件名与超时口径。 */
public final class DeliveryFiles {

    public static final Duration PACKAGE_TIMEOUT = Duration.ofSeconds(120);
    public static final int MIX_ATTEMPTS = 3;
    public static final String RAW_FILE = "raw.mp4";
    public static final String FINAL_FILE = "final.mp4";
    public static final String AIGC_TAG = "AIGC";
    public static final String AIGC_STATEMENT = "内容由 AI 生成";

    private DeliveryFiles() {
    }
}
