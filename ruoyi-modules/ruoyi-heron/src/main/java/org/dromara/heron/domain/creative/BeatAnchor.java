package org.dromara.heron.domain.creative;

/** 实测拍点的时刻与强度。 */
public record BeatAnchor(String id, int timeMs, double strength) { }
