package org.dromara.heron.service;

import org.dromara.common.core.domain.PageResult;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.heron.domain.bo.VideoProjectBo;
import org.dromara.heron.domain.bo.VideoProjectQueryBo;
import org.dromara.heron.domain.bo.VideoProjectRunBo;
import org.dromara.heron.domain.vo.ProjectRunVo;
import org.dromara.heron.domain.vo.VideoProjectVo;

import java.util.List;

/**
 * 视频项目入口：项目生命周期、Run 发起与历史查询。
 */
public interface IVideoProjectService {

    /**
     * 分页查询项目；非超管且无产线全量权限时只看本人项目。
     *
     * @param bo        查询条件
     * @param pageQuery 分页参数
     * @return 项目分页结果
     */
    PageResult<VideoProjectVo> queryPageList(VideoProjectQueryBo bo, PageQuery pageQuery);

    /**
     * 查询项目详情，并派生活动 Run 的实时状态。
     *
     * @param projectId 项目 ID
     * @return 项目详情
     * @throws org.dromara.heron.domain.HeronAccessException 项目不存在或无权查看（按 404 隐藏）
     */
    VideoProjectVo queryById(long projectId);

    /**
     * 新建项目；归属人为当前登录用户，初始状态 draft。
     *
     * @param bo 项目参数
     * @return 新建后的项目
     */
    VideoProjectVo insertByBo(VideoProjectBo bo);

    /**
     * 编辑项目；运行时拒绝修改，按 revision 做 CAS。
     *
     * @param bo 项目参数
     * @return 更新后的项目
     * @throws org.dromara.heron.domain.HeronBusinessException 项目不存在、版本冲突或正在运行
     */
    VideoProjectVo updateByBo(VideoProjectBo bo);

    /**
     * 发起一次 Run；已有在途 Run 时拒绝。
     *
     * @param projectId 项目 ID
     * @param bo        运行参数
     * @return 新 Run 的凭据
     * @throws org.dromara.heron.domain.HeronBusinessException 在途 Run、来源缺失或准入失败
     */
    ProjectRunVo createRun(long projectId, VideoProjectRunBo bo);

    /**
     * 查询项目的历史 Run。
     *
     * @param projectId 项目 ID
     * @return Run 列表，按创建时间倒序
     */
    List<ProjectRunVo> queryRuns(long projectId);
}
