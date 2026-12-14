package org.dromara.heron.content.research;

import tools.jackson.databind.JsonNode;

/**
 * 研究期的数据集取数端口：上游取材只认这个接口，具体取数由视频线的数据证据实现。
 *
 * <p>端口归消费方所有，{@code content} 因此不依赖 {@code video.evidence}。
 */
public interface DatasetSnapshotSource {

    /**
     * 取数据源最近若干点的快照。
     *
     * @param sourceKey 数据源键
     * @param points    需要的点数
     * @return 快照 JSON；源不可用时抛业务异常，由调用方决定如何如实上报
     */
    JsonNode snapshot(String sourceKey, int points);
}
