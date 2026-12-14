package org.dromara.heron.domain.creative;

/** 可定位到镜头与证据的审片发现。 */
public record QualityFinding(String code, String severity, String description, String affectedShotId, String evidence) { }
