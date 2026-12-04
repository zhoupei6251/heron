package org.dromara.heron.content.article.v2;

import java.util.List;

/**
 * 一条可核验的内容主张。
 *
 * <p>数字、日期、引语、比较和因果都单独成 Claim；一个 Claim 可以关联多个原文段，
 * 不再要求“一段只能有一段引文”。状态只有通过/不通过/无需核验，不能用低分代替不通过。
 */
public record ArticleClaim(String claimId, String blockId, String type, String text,
                           String severity, String status, List<ClaimEvidence> evidence, String issue) {

    public static final String TYPE_NUMBER = "NUMBER";
    public static final String TYPE_DATE = "DATE";
    public static final String TYPE_QUOTE = "QUOTE";
    public static final String TYPE_BLOCK_COVERAGE = "BLOCK_COVERAGE";
    public static final String TYPE_TITLE = "TITLE";

    public static final String SEVERITY_CRITICAL = "CRITICAL";
    public static final String SEVERITY_NORMAL = "NORMAL";

    public static final String STATUS_SUPPORTED = "SUPPORTED";
    public static final String STATUS_UNSUPPORTED = "UNSUPPORTED";
    public static final String STATUS_NOT_REQUIRED = "NOT_REQUIRED";

    public ArticleClaim {
        claimId = claimId == null ? "" : claimId;
        blockId = blockId == null ? "" : blockId;
        type = type == null ? "" : type;
        text = text == null ? "" : text;
        severity = severity == null || severity.isBlank() ? SEVERITY_NORMAL : severity;
        status = status == null || status.isBlank() ? STATUS_UNSUPPORTED : status;
        evidence = evidence == null ? List.of() : List.copyOf(evidence);
        issue = issue == null ? "" : issue;
    }

    /** 证据只记录定位与原文，不记录模型解释。 */
    public record ClaimEvidence(String segmentId, int start, int end, String quote, String relation) {
        public ClaimEvidence {
            segmentId = segmentId == null ? "" : segmentId;
            quote = quote == null ? "" : quote;
            relation = relation == null || relation.isBlank() ? "SUPPORTS" : relation;
        }
    }

    public boolean supported() {
        return STATUS_SUPPORTED.equals(status) || STATUS_NOT_REQUIRED.equals(status);
    }

    public static ArticleClaim supported(String claimId, String blockId, String type, String text,
                                         String severity, List<ClaimEvidence> evidence) {
        return new ArticleClaim(claimId, blockId, type, text, severity, STATUS_SUPPORTED, evidence, "");
    }

    public static ArticleClaim unsupported(String claimId, String blockId, String type, String text,
                                           String severity, String issue) {
        return new ArticleClaim(claimId, blockId, type, text, severity, STATUS_UNSUPPORTED, List.of(), issue);
    }
}
