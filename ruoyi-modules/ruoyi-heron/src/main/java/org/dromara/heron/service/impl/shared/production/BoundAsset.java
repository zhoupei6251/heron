package org.dromara.heron.service.impl.shared.production;

import tools.jackson.databind.JsonNode;

/**
 * Run 绑定的资产快照：绑定行 + 不可变版本在阶段执行开始时读出，随后冻结进 stage-state。
 *
 * <p>阶段执行只读这份快照，不再回查 heron_run_asset；运行中改绑定不会替换已开跑的资产。
 *
 * @param assetType    CHARACTER / SCENE / PROP / STYLE / BGM / VOICE
 * @param code         同类型内稳定编码
 * @param name         展示名称
 * @param mode         AUTO / PREFERRED / PINNED
 * @param usageRole    使用位置
 * @param versionNo    不可变版本号
 * @param prompt       版本提示词
 * @param source       版本来源（本地路径或外部地址）
 * @param license      授权
 * @param compatibility 适用画幅/镜头/动作范围
 * @param manifest     版本清单 JSON；可为空
 */
public record BoundAsset(String assetType, String code, String name, String mode, String usageRole,
                         Integer versionNo, String prompt, String source, String license,
                         String compatibility, JsonNode manifest) {

    public boolean pinned() {
        return "PINNED".equals(mode);
    }

    public boolean preferred() {
        return "PREFERRED".equals(mode);
    }
}
