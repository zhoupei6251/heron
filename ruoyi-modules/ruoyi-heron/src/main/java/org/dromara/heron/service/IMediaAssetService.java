package org.dromara.heron.service;

import org.dromara.common.core.domain.PageResult;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.heron.domain.bo.MediaAssetBo;
import org.dromara.heron.domain.bo.MediaAssetQueryBo;
import org.dromara.heron.domain.bo.MediaAssetSelectionBo;
import org.dromara.heron.domain.vo.MediaAssetSelectionVo;
import org.dromara.heron.domain.vo.MediaAssetVo;
import org.springframework.web.multipart.MultipartFile;

import java.util.Collection;

/** 素材入库、治理与场景选材。 */
public interface IMediaAssetService {

    /**
     * 分页查询素材，支持名称模糊、许可/类型等值与创建时间范围过滤。
     *
     * @param bo        查询条件
     * @param pageQuery 分页参数
     * @return 素材分页结果
     */
    PageResult<MediaAssetVo> queryPageList(MediaAssetQueryBo bo, PageQuery pageQuery);

    /**
     * 按主键查询素材。
     *
     * @throws org.dromara.heron.domain.HeronBusinessException 素材不存在（404）
     */
    MediaAssetVo queryById(long assetId);

    /**
     * 新增素材：校验许可白名单与来源/许可证明，上传对象存储后写入元数据。
     *
     * <p>元数据写入失败时回收已上传对象，不留下孤儿文件。
     *
     * @param file 图片文件，仅接受 PNG/JPEG 且受大小上限约束
     * @throws org.dromara.heron.domain.HeronBusinessException 元数据不完整、许可未知或缺少署名要求（400）、
     *         写入失败（503）
     */
    MediaAssetVo insertByBo(MediaAssetBo bo, MultipartFile file);

    /**
     * 修改素材元数据（不替换文件）。
     *
     * @throws org.dromara.heron.domain.HeronBusinessException 缺少主键或元数据非法（400）、
     *         素材已被删除或并发冲突（409）
     */
    MediaAssetVo updateByBo(MediaAssetBo bo);

    /**
     * 批量删除素材，单次最多 100 个。
     *
     * @return 至少删除一条时为 true
     * @throws org.dromara.heron.domain.HeronBusinessException 主键缺失或超批量（400）、
     *         任一素材不存在或已删除（404）
     */
    Boolean deleteWithValidByIds(Collection<Long> ids);

    /**
     * 为场景选材：按显式 ID、来源地址或自动匹配取一张许可明确的图片。
     *
     * <p>不再适合生产时返回 {@code TEXT_ONLY} 结果并携带 reason code，不抛异常；
     * 由调用方把场景退回纯文字画面。
     *
     * @throws org.dromara.heron.domain.HeronBusinessException 场景信息或方向参数非法（400）
     */
    MediaAssetSelectionVo selectForScene(MediaAssetSelectionBo request);
}
