package org.dromara.heron.domain.creative;

/** 音乐段落在成片中的起止时间。 */
public record MusicSection(String label, int startMs, int endMs) { }
