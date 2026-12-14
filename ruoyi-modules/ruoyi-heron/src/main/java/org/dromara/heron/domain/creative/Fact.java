package org.dromara.heron.domain.creative;

import java.util.List;

/** 知识底稿中带证据引用的事实。 */
public record Fact(String id, String statement, List<String> evidenceIds) {
    public Fact { evidenceIds = List.copyOf(evidenceIds); }
}
