package org.dromara.heron.service.impl.shared.production;

import java.time.Duration;

/** 生产交付阶段共用的文件名与超时口径。 */
public final class DeliveryFiles {

    public static final Duration PACKAGE_TIMEOUT = Duration.ofSeconds(120);
    public static final Duration RENDER_TIMEOUT = Duration.ofSeconds(600);
    public static final Duration PROBE_TIMEOUT = Duration.ofSeconds(30);
    public static final Duration CHECK_TIMEOUT = Duration.ofSeconds(240);
    public static final Duration VOICE_TIMEOUT = Duration.ofSeconds(120);
    public static final int SHEET_TILES = 6;
    public static final String VARS_FILE = "vars.json";
    public static final String SHEET_FILE = "contact.png";
    public static final String VOICE_FILE = "narration.mp3";
    public static final String SUBTITLES_FILE = "subs.vtt";
    public static final String COMPOSITION_DIR = "composition";
    public static final String FONT_NAME = "NotoSansSC-Regular.otf";
    public static final int MIX_ATTEMPTS = 3;
    public static final String RAW_FILE = "raw.mp4";
    public static final String FINAL_FILE = "final.mp4";
    public static final String AIGC_TAG = "AIGC";
    public static final String AIGC_STATEMENT = "内容由 AI 生成";

    private DeliveryFiles() {
    }
}
