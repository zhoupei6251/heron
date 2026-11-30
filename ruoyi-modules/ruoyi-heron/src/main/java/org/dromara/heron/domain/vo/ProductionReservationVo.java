package org.dromara.heron.domain.vo;

/**
 * 业务 domain 预留的不可变版本与冻结输入。
 *
 * @param versionId 预留的版本 id
 * @param ownerId   版本归属人
 * @param inputJson 冻结输入 JSON，同时用于计算 inputHash
 */
public record ProductionReservationVo(long versionId, long ownerId, String inputJson) {
}
