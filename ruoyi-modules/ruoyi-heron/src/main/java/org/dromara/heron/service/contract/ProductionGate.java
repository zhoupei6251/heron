package org.dromara.heron.service.contract;

import java.util.Map;

/** 一道生产闸的结果：哪道闸、查的输入、为什么通过/拒绝，以及可复核的实测值。 */
public record ProductionGate(String gate, String inputLocator, String reason, Map<String, Object> measured,
                             boolean passed, String status, String code) {

    public ProductionGate(String gate, String inputLocator, String reason, Map<String, Object> measured,
                          boolean passed) {
        this(gate, inputLocator, reason, measured, passed, null, null);
    }

    public ProductionGate(String gate, String inputLocator, String reason, Map<String, Object> measured) {
        this(gate, inputLocator, reason, measured, true);
    }
}
