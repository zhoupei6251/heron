package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

/**
 * 跨图文与 Vibe 的版本化账号画像；一次 Decision / Run 冻结指定版本与内容哈希，
 * 画像后续改版不改变已冻结产出物。
 *
 * <p>列表型字段以 JSON 文本落库；运行时由 {@code AccountProfileService} 解析为不可变快照。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_content_account_profile")
public class HeronContentAccountProfile extends BaseEntity {

    /** 草稿：尚未选作 ACTIVE。 */
    public static final String STATUS_DRAFT = "DRAFT";
    /** 当前生效版本；同一账号至多一条 ACTIVE。 */
    public static final String STATUS_ACTIVE = "ACTIVE";
    /** 被新版本取代，只作历史回溯。 */
    public static final String STATUS_ARCHIVED = "ARCHIVED";

    @TableId
    private Long id;
    /** 账号别名，与图文自动槽位、选题决策使用同一套取值。 */
    private String accountId;
    /** 画像版本号；同账号内唯一。 */
    private String version;
    /** DRAFT / ACTIVE / ARCHIVED。 */
    private String status;
    /** 目标平台列表，JSON 数组文本。 */
    private String platformsJson;
    /** 读者画像描述。 */
    private String audience;
    /** 栏目 / 选题方向列表，JSON 数组文本。 */
    private String topicsJson;
    /** 表达文风规则，只约束表达方式。 */
    private String voice;
    /** 红线（禁止项）列表，JSON 数组文本；只做限制，不引入新事实。 */
    private String redLinesJson;
    /** 视觉身份约束。 */
    private String visualIdentity;
    /** 已验证有效的表达范式列表，JSON 数组文本。 */
    private String successfulPatternsJson;
    /** 反例列表，JSON 数组文本。 */
    private String negativeExamplesJson;
    /** 快照内容哈希；由服务端按规范化内容计算，不落易变时间戳。 */
    private String contentHash;
    /** 遗留正例语料产物引用，只读兼容。 */
    private Long positiveCorpusArtifactId;
    /** 遗留反例语料产物引用，只读兼容。 */
    private Long negativeCorpusArtifactId;
}
