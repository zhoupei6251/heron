package org.dromara.heron.studio.production;

import org.dromara.heron.domain.HeronVideoProject;
import org.dromara.heron.domain.bo.VideoProjectBo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 手工项目不携带 Topic 身份：BO 没有决策/认领/账号/角度身份字段，Mapstruct 映射按同名属性拷贝，
 * 实体这些列保持空。纯反射断言，不连数据库、不启动 Spring 上下文。
 */
class VideoProjectServiceImplTest {

    private static final Set<String> TOPIC_IDENTITY_FIELDS = Set.of(
        "topicSnapshotId", "topicDecisionId", "topicReservationId", "accountId", "angleHash");

    @Test
    @DisplayName("手工项目 BO 不携带 Topic 身份字段，实体身份列保持为空")
    void manualProjectKeepsTopicIdentityEmpty() {
        Set<String> boFields = fields(VideoProjectBo.class);
        assertTrue(boFields.stream().noneMatch(TOPIC_IDENTITY_FIELDS::contains),
            "手工项目 BO 不应暴露 Topic 身份字段");

        HeronVideoProject entity = new HeronVideoProject();
        for (String field : TOPIC_IDENTITY_FIELDS) {
            assertNull(read(entity, field), "手工项目实体 " + field + " 必须为空");
        }
    }

    private static Set<String> fields(Class<?> type) {
        return java.util.Arrays.stream(type.getDeclaredFields())
            .map(Field::getName)
            .collect(Collectors.toSet());
    }

    private static Object read(HeronVideoProject entity, String fieldName) {
        try {
            Field field = HeronVideoProject.class.getDeclaredField(fieldName);
            field.setAccessible(true);
            return field.get(entity);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
