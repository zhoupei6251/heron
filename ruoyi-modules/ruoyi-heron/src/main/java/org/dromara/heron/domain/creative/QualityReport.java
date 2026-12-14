package org.dromara.heron.domain.creative;

import java.util.List;

/** 质量裁决及可回查的证据。 */
public record QualityReport(String targetId, String qualityType, Verdict verdict, Double score,
                            List<QualityFinding> findings, List<String> repairTargets,
                            List<ReviewFrame> samples, java.util.Map<String, Integer> dimensions) {
    public QualityReport(String targetId, String qualityType, Verdict verdict, Double score,
                         List<QualityFinding> findings, List<String> repairTargets) {
        this(targetId, qualityType, verdict, score, findings, repairTargets, List.of(), java.util.Map.of());
    }

    public QualityReport {
        findings = List.copyOf(findings);
        repairTargets = List.copyOf(repairTargets);
        samples = samples == null ? List.of() : List.copyOf(samples);
        dimensions = dimensions == null ? java.util.Map.of() : java.util.Map.copyOf(dimensions);
    }
}
