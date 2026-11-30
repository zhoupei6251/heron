package org.dromara.heron.domain.bo;

import io.github.linpeilie.annotations.AutoMapper;
import jakarta.validation.constraints.*;
import lombok.Data;
import org.dromara.common.core.validate.EditGroup;
import org.dromara.heron.domain.HeronNewsSource;
import java.io.Serializable;

/** 来源维护输入，不允许客户端覆盖抓取租约和错误事实。 */
@Data
@AutoMapper(target = HeronNewsSource.class, reverseConvertGenerate = false)
public class NewsSourceBo implements Serializable {
    /** 编辑时必填；新增由服务端生成。 */
    @NotNull(groups = EditGroup.class) private Long id;
    @NotBlank @Size(max = 100) private String name;
    /** 抓取适配器类型，只接受枚举内的取值。 */
    @NotBlank
    @Pattern(regexp = "rss|atom|text|weibo|baidu|toutiao|bilibili|thepaper|zhihu|newsnow")
    private String sourceType;
    /** 抓取地址，服务端会按 sourceType 再次校验。 */
    @NotBlank @Size(max = 2048) private String url;
    /** 采集间隔秒数，最小 60。 */
    @NotNull @Min(60) private Integer intervalSeconds;
    /** 启停状态：0 启用，1 停用（与直觉相反）。 */
    @NotBlank @Pattern(regexp = "0|1") private String enabled;
    /** 源级自动产出开关：0 开、1 关；新增缺省为关，编辑不传保持原值。 */
    @Pattern(regexp = "0|1") private String auto;
}
