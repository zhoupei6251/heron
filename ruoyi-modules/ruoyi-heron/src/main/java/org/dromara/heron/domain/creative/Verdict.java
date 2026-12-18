package org.dromara.heron.domain.creative;

/** 审片裁决；HUMAN_REVIEW 只表示确定性技术检查通过、待人工审片，不是视觉 PASS。 */
public enum Verdict { PASS, REPAIR, REJECT, HUMAN_REVIEW }
