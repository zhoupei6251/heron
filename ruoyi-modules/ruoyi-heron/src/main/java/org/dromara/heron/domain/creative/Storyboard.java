package org.dromara.heron.domain.creative;

import java.util.List;

/** 分镜描述意图，镜头代码和成片不写回该契约。 */
public record Storyboard(VideoSpec videoSpec, List<ShotPlan> shots, List<DisplayClaim> displayClaims) {
    public Storyboard(VideoSpec videoSpec, List<ShotPlan> shots) {
        this(videoSpec, shots, List.of());
    }

    public Storyboard {
        shots = List.copyOf(shots);
        displayClaims = displayClaims == null ? List.of() : List.copyOf(displayClaims);
    }

    public Storyboard withDisplayClaims(List<DisplayClaim> claims) {
        return new Storyboard(videoSpec, shots, claims);
    }
}
