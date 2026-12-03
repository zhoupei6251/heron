package org.dromara.heron.service.impl.shared.production;

import java.util.List;

/** 读取一次 Run 绑定的资产版本；未绑定返回空列表，绑定指向已删除数据则抛 409。 */
public interface RunAssetResolver {

    /**
     * @param runId Run ID
     * @return 绑定资产快照，按类型与编码稳定排序
     */
    List<BoundAsset> resolve(long runId);
}
