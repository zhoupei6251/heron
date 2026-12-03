package org.dromara.heron.domain.bo;

import io.github.linpeilie.annotations.AutoMapper;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.dromara.common.core.validate.AddGroup;
import org.dromara.common.core.validate.EditGroup;
import org.dromara.heron.domain.HeronVideoProject;

import java.io.Serial;
import java.io.Serializable;

/** 视频项目新建/编辑参数；状态与归属由服务端维护。 */
@Data
@AutoMapper(target = HeronVideoProject.class, reverseConvertGenerate = false)
public class VideoProjectBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 编辑时必填；新增由服务端生成。 */
    private Long id;

    @NotBlank(message = "项目标题不能为空", groups = {AddGroup.class, EditGroup.class})
    @Size(max = 200, message = "项目标题不能超过 200 字", groups = {AddGroup.class, EditGroup.class})
    private String title;

    @Size(max = 4000, message = "选题不能超过 4000 字", groups = {AddGroup.class, EditGroup.class})
    private String topic;

    @Size(max = 2000, message = "项目备注不能超过 2000 字", groups = {AddGroup.class, EditGroup.class})
    private String description;

    /** manual/candidate/research/scheduled；新增缺省为 manual。 */
    @Size(max = 24, message = "来源类型不能超过 24 字", groups = {AddGroup.class, EditGroup.class})
    private String originType;

    /** 候选或研究来源引用；手工选题为空。 */
    private Long originRefId;

    /** 默认配置 JSON；为空时服务端写 {@code {}}。 */
    @Size(max = 8000, message = "项目配置不能超过 8000 字", groups = {AddGroup.class, EditGroup.class})
    private String projectConfig;

    /** 编辑时的 CAS 版本号，必须与库中 revision 一致。 */
    @NotNull(message = "项目版本号不能为空", groups = EditGroup.class)
    private Long revision;
}
