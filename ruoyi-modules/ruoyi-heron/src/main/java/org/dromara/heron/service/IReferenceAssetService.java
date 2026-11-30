package org.dromara.heron.service;

import org.dromara.common.core.domain.PageResult;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.heron.domain.HeronTrendVideo;
import org.dromara.heron.domain.bo.ReferenceAssetQueryBo;
import org.dromara.heron.domain.vo.ReferenceAssetVo;

import java.util.List;

/** 参考素材治理：候选登记、授权、受控下载与 OSS 定稿。 */
public interface IReferenceAssetService {

    /**
     * 从热榜候选登记参考素材：按时长上限过滤，按平台 + 视频号去重，并立即做一次许可检查。
     */
    void registerFromTrend(List<HeronTrendVideo> videos);

    /**
     * 分页查询参考素材，支持平台、视频号、状态与许可状态过滤。
     */
    PageResult<ReferenceAssetVo> queryPageList(ReferenceAssetQueryBo bo, PageQuery pageQuery);

    /**
     * 按主键查询参考素材。
     *
     * @throws org.dromara.heron.domain.HeronBusinessException 素材不存在（404）
     */
    ReferenceAssetVo queryById(long assetId);

    /**
     * 重新检查来源可用性与许可：来源缺失、超时长等记失败；许可未知转待授权，许可明确则直接下载。
     *
     * <p>已进入授权/下载/已定稿状态的素材不再重复检查。
     *
     * @throws org.dromara.heron.domain.HeronBusinessException 当前状态不能检查（409）
     */
    ReferenceAssetVo check(long assetId);

    /**
     * 人工授权或限制参考素材：必须填写理由。
     *
     * <p>授权通过后立即尝试下载；拒绝则只落状态，不触发下载。
     *
     * @param allowed true 表示允许下载，false 表示限制
     * @throws org.dromara.heron.domain.HeronBusinessException 理由为空（400）、当前状态不能授权（409）
     */
    ReferenceAssetVo authorize(long assetId, boolean allowed, String reason);

    /**
     * 受控下载参考素材：占用并发许可与容量额度后下载并定稿到 OSS。
     *
     * <p>失败时回收未定稿对象并写回失败原因；下载中或租约未失效时拒绝重复下载。
     *
     * @throws org.dromara.heron.domain.HeronBusinessException 尚未授权（409）、正在下载（409）、
     *         并发或容量已满（429）、来源不可用（409）
     */
    ReferenceAssetVo acquire(long assetId);
}
