package org.dromara.heron.domain.creative;

import java.util.List;

/** 视觉方向择优结果：选中方向与每个落选方向的理由，随视觉圣经一起冻结。 */
public record DirectionChoice(VisualDirection selected, List<RejectedDirection> rejected) {
    public DirectionChoice {
        rejected = rejected == null ? List.of() : List.copyOf(rejected);
    }

    /** 一个落选方向及其落选理由。 */
    public record RejectedDirection(String id, String school, String reason) { }
}
