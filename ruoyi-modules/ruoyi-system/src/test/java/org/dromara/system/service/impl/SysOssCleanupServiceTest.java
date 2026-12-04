package org.dromara.system.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.oss.client.OssClient;
import org.dromara.system.api.OssReferenceGuard;
import org.dromara.system.config.SysOssCleanupProperties;
import org.dromara.system.domain.SysOss;
import org.dromara.system.domain.SysUser;
import org.dromara.system.mapper.SysOssMapper;
import org.dromara.system.mapper.SysUserMapper;
import org.dromara.system.service.ISysOssCleanupService.CleanupReport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SysOssCleanupServiceTest {

    private final SysOssMapper ossMapper = mock(SysOssMapper.class);
    private final SysUserMapper userMapper = mock(SysUserMapper.class);
    private final OssClient ossClient = mock(OssClient.class);
    private final SysOssCleanupProperties properties = new SysOssCleanupProperties();
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @BeforeEach
    void initTableInfo() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "test"), SysOss.class);
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "test"), SysUser.class);
        properties.setDryRun(false);
        properties.setGraceDays(30);
        when(userMapper.selectList(any())).thenReturn(List.of());
        when(ossMapper.selectList(any())).thenReturn(List.of(), List.of());
    }

    @Test
    void firstMissingObjectIsMarkedButNotDeleted() {
        SysOss row = row(100L, "missing.jpg", null);
        when(ossMapper.selectList(any())).thenReturn(List.of(row), List.of());
        when(ossClient.exists(argThat(key -> key != null && key.startsWith("_cleanup_probe/")))).thenReturn(false);
        when(ossClient.exists("missing.jpg")).thenReturn(false);

        CleanupReport report = run(List.of());

        assertEquals(1, report.marked());
        assertEquals(0, report.deleted());
        ArgumentCaptor<LambdaUpdateWrapper<SysOss>> update = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(ossMapper).update(isNull(), update.capture());
        assertTrue(update.getValue().getSqlSet().contains("ext1"));
        assertTrue(update.getValue().getParamNameValuePairs().values().stream()
            .anyMatch(value -> String.valueOf(value).contains("ossMissingSince")));
    }

    @Test
    void missingBeyondGraceIsDeletedWhenNotDryRun() {
        SysOss row = row(101L, "old.jpg", "{\"source\":\"heron\",\"ossMissingSince\":\"2026-01-01T00:00:00\"}");
        when(ossMapper.selectList(any())).thenReturn(List.of(row), List.of());
        when(ossClient.exists(argThat(key -> key != null && key.startsWith("_cleanup_probe/")))).thenReturn(false);
        when(ossClient.exists("old.jpg")).thenReturn(false);
        when(ossMapper.deleteById(101L)).thenReturn(1);

        CleanupReport report = run(List.of());

        assertEquals(1, report.deleted());
        verify(ossMapper).deleteById(101L);
    }

    @Test
    void existingObjectClearsMissingMark() {
        SysOss row = row(102L, "ok.jpg",
            "{\"source\":\"heron\",\"ossMissingSince\":\"2026-01-01T00:00:00\",\"ossMissingChecks\":3}");
        when(ossMapper.selectList(any())).thenReturn(List.of(row), List.of());
        when(ossClient.exists(argThat(key -> key != null && key.startsWith("_cleanup_probe/")))).thenReturn(false);
        when(ossClient.exists("ok.jpg")).thenReturn(true);

        CleanupReport report = run(List.of());

        assertEquals(1, report.exists());
        assertEquals(1, report.cleared());
        verify(ossMapper).update(any(), any());
    }

    @Test
    void referencedObjectIsNeverHeadedOrDeleted() {
        SysOss row = row(103L, "referenced.jpg", "{\"ossMissingSince\":\"2026-01-01T00:00:00\"}");
        when(ossMapper.selectList(any())).thenReturn(List.of(row), List.of());
        when(ossClient.exists(argThat(key -> key != null && key.startsWith("_cleanup_probe/")))).thenReturn(false);
        OssReferenceGuard guard = ids -> Set.of(103L);

        CleanupReport report = run(List.of(guard));

        assertEquals(1, report.referenced());
        verify(ossClient, never()).exists("referenced.jpg");
        verify(ossMapper, never()).deleteById(103L);
    }

    @Test
    void excludedVideosPrefixIsSkipped() {
        SysOss row = row(104L, "videos/7/a.mp4", null);
        when(ossMapper.selectList(any())).thenReturn(List.of(row), List.of());
        when(ossClient.exists(argThat(key -> key != null && key.startsWith("_cleanup_probe/")))).thenReturn(false);

        CleanupReport report = run(List.of());

        assertEquals(1, report.excluded());
        verify(ossClient, never()).exists("videos/7/a.mp4");
    }

    @Test
    void dryRunOnlyCountsWouldDelete() {
        properties.setDryRun(true);
        SysOss row = row(105L, "old.jpg", "{\"ossMissingSince\":\"2026-01-01T00:00:00\"}");
        when(ossMapper.selectList(any())).thenReturn(List.of(row), List.of());
        when(ossClient.exists(argThat(key -> key != null && key.startsWith("_cleanup_probe/")))).thenReturn(false);
        when(ossClient.exists("old.jpg")).thenReturn(false);

        CleanupReport report = run(List.of());

        assertFalse(report.skipped());
        assertEquals(1, report.wouldDelete());
        verify(ossMapper, never()).deleteById(105L);
    }

    private CleanupReport run(List<OssReferenceGuard> guards) {
        return new TestService(guards).runOnce();
    }

    /**
     * 绕开真实 Redis 与 OSS 工厂，只验证清理判定逻辑。
     */
    private final class TestService extends SysOssCleanupServiceImpl {

        private TestService(List<OssReferenceGuard> guards) {
            super(ossMapper, userMapper, properties, jsonMapper, guards);
        }

        @Override
        protected boolean tryLock(String runId) {
            return true;
        }

        @Override
        protected void releaseLock(String runId) {
        }

        @Override
        protected long readCursor() {
            return 0L;
        }

        @Override
        protected void writeCursor(long cursor) {
        }

        @Override
        protected void resetCursor() {
        }

        @Override
        protected OssClient ossClient(String service) {
            return ossClient;
        }

        @Override
        protected void evictCache(Long ossId) {
        }
    }

    private static SysOss row(long id, String key, String ext1) {
        SysOss row = new SysOss();
        row.setOssId(id);
        row.setService("minio");
        row.setFileName(key);
        row.setExt1(ext1);
        row.setCreateTime(LocalDateTime.now().minusDays(40));
        return row;
    }
}
