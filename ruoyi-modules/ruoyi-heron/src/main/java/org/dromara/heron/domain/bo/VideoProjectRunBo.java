package org.dromara.heron.domain.bo;

import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/** 发起项目 Run 的参数；requestKey 为空时由服务端生成。 */
@Data
public class VideoProjectRunBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 幂等键；同一项目下重复提交返回同一任务。 */
    @Size(max = 64, message = "请求键不能超过 64 字")
    private String requestKey;

    /** initial/rerun/repair/variation；缺省 initial。 */
    @Size(max = 20, message = "运行类型不能超过 20 字")
    private String runKind;

    /** 派生自哪一轮 Run；首次运行为空。 */
    private Long parentRunId;
}
