package org.dromara.heron.domain.bo;

import java.util.Map;

/**
 * 人工编辑策划结论的请求。
 *
 * <p>策划结论按 story/1 的 JSON 形状原样收：字段多且互相嵌套（主角、张力、主张、落点、受影响方），
 * 拆成平铺的字段反而要让页面自己拼装一套平铺结构再翻译回去。
 *
 * <p>只有数据看板线与趋势洞察线的作品带策划结论，其余作品没有可编辑的 story。
 *
 * @param requestKey       幂等键，1-64 位字母、数字或 {@code . _ : -}
 * @param expectedRevision 草稿当前版本号，防止覆盖别人的改动；必须大于 0
 * @param story            编辑后的策划结论 story/1；basis 由服务端沿用上一版，传入值会被覆盖
 */
public record VideoStoryBo(String requestKey, Long expectedRevision, Map<String, Object> story) { }
