package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronReferenceCard;
import org.dromara.heron.domain.bo.ReferenceCardDraftBo;

import java.time.LocalDateTime;

/** 参考卡工作台的摘要；仅详情返回正文。 */
@Data
@AutoMapper(target = HeronReferenceCard.class)
public class ReferenceCardVo {
    private Long id;
    private String cardKey;
    private String title;
    private String sourceRepo;
    private String sourcePath;
    private String sourceUrl;
    private String legacyCardId;
    private String status;
    private Integer version;
    private LocalDateTime updateTime;

    /** 兼容已有旧货架：有旧 ID 的 raw 卡仍然在架。 */
    public boolean isOnShelf() {
        return !"retired".equals(status) && (legacyCardId != null || "adapted".equals(status));
    }

    /** 原文只读；draft 与当前上架正文彼此独立。 */
    public record Detail(ReferenceCardVo card, String rawBody, String adaptedBody, ReferenceCardDraftBo draft) { }

    /** 引用已有配方时供选择的工具 ID 和标题。 */
    public record Option(String id, String title) { }
}
