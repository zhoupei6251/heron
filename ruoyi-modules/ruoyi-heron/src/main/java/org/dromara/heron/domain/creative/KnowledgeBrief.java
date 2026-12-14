package org.dromara.heron.domain.creative;

import java.util.List;

/** 知识真值，不从最终字幕回推。 */
public record KnowledgeBrief(String topic, String coreQuestion, String coreThesis, List<Fact> facts,
                                List<Evidence> evidence, List<String> uncertaintyNotes) {
    public KnowledgeBrief {
        facts = List.copyOf(facts);
        evidence = List.copyOf(evidence);
        uncertaintyNotes = List.copyOf(uncertaintyNotes);
    }
}
