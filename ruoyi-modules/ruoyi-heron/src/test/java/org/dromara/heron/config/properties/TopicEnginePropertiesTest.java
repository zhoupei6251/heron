package org.dromara.heron.config.properties;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 快照扫描窗口、扫描上限与分线配额默认值显式；键名按业务线命名。 */
class TopicEnginePropertiesTest {

    @Test
    void defaultsAreExplicitAndBusinessLineNamed() {
        var properties = new TopicEngineProperties();

        assertThat(properties.getSnapshotScanWindowHours()).isEqualTo(168);
        assertThat(properties.getSnapshotScanLimit()).isEqualTo(500);
        assertThat(properties.getSnapshotArticleLimit()).isEqualTo(20);
        assertThat(properties.getSnapshotVideoLimit()).isEqualTo(10);
    }

    @Test
    void settersBindPerLineQuotas() {
        var properties = new TopicEngineProperties();
        properties.setSnapshotArticleLimit(12);
        properties.setSnapshotVideoLimit(6);
        properties.setSnapshotScanLimit(100);
        properties.setSnapshotScanWindowHours(72);

        assertThat(properties.getSnapshotArticleLimit()).isEqualTo(12);
        assertThat(properties.getSnapshotVideoLimit()).isEqualTo(6);
        assertThat(properties.getSnapshotScanLimit()).isEqualTo(100);
        assertThat(properties.getSnapshotScanWindowHours()).isEqualTo(72);
    }
}
