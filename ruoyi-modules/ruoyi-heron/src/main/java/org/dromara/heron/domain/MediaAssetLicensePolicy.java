package org.dromara.heron.domain;

import java.util.Set;

/** 素材生产许可白名单；未知、空白和自定义许可一律不放行。 */
public final class MediaAssetLicensePolicy {

    /** 无法识别的许可统一记为 UNKNOWN。 */
    public static final String UNKNOWN = "UNKNOWN";
    /** 允许进入生产的许可集合；UNKNOWN 不在其中，未知许可必须被拒绝。 */
    public static final Set<String> ALLOWED = Set.of("OWNED", "PUBLIC_DOMAIN", "CC0", "CC_BY", "CC_BY_SA");

    private MediaAssetLicensePolicy() { }

    /**
     * 判断许可是否要求署名。
     *
     * @param licenseCode 素材登记或许可证原文，大小写与首尾空白不敏感
     * @return 仅 CC_BY / CC_BY_SA 返回 true
     */
    public static boolean requiresAttribution(String licenseCode) {
        String normalized = licenseCode == null ? "" : licenseCode.trim().toUpperCase(java.util.Locale.ROOT);
        return "CC_BY".equals(normalized) || "CC_BY_SA".equals(normalized);
    }

    /**
     * 判断许可是否显式属于生产白名单。
     *
     * @param licenseCode 素材登记或许可证原文，大小写与首尾空白不敏感
     * @return true 表示可进入生产；null、空白与白名单外的自定义许可一律 false
     */
    public static boolean isAllowed(String licenseCode) {
        return licenseCode != null && ALLOWED.contains(licenseCode.trim().toUpperCase(java.util.Locale.ROOT));
    }

    /**
     * 规范化许可代码；无法识别时统一返回 UNKNOWN，交由调用方拒绝。
     *
     * @param licenseCode 待规范化代码
     * @return 大写代码或 UNKNOWN
     */
    public static String normalize(String licenseCode) {
        if (licenseCode == null || licenseCode.isBlank()) {
            return UNKNOWN;
        }
        String normalized = licenseCode.trim().toUpperCase(java.util.Locale.ROOT);
        return ALLOWED.contains(normalized) ? normalized : UNKNOWN;
    }
}
