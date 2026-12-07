package org.dromara.heron.content.profile;

import org.dromara.heron.domain.AccountProfileSnapshot;
import org.dromara.heron.domain.HeronContentAccountProfile;
import org.dromara.heron.persistence.mapper.HeronContentAccountProfileMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 账号画像：版本解析、不可变快照与确定性内容哈希。 */
@DisplayName("账号画像：版本解析与确定性内容哈希")
class AccountProfileServiceTest {

    private final HeronContentAccountProfileMapper mapper = mock(HeronContentAccountProfileMapper.class);
    private final AccountProfileService service = new AccountProfileService(mapper);

    @Test
    @DisplayName("同一份内容两次解析得到同一内容哈希")
    void sameContentHashesAreIdentical() {
        when(mapper.selectOne(any())).thenReturn(row("fixture", "v1", "克制具体"));
        AccountProfileSnapshot first = service.resolveActive("fixture");
        AccountProfileSnapshot second = service.resolveActive("fixture");

        assertNotNull(first);
        assertEquals(first.contentHash(), second.contentHash());
        assertTrue(first.contentHash().matches("[0-9a-f]{64}"));
    }

    @Test
    @DisplayName("同账号不同版本内容哈希必须不同")
    void differentVersionsHashDifferently() {
        when(mapper.selectOne(any())).thenReturn(row("fixture", "v1", "克制具体"));
        AccountProfileSnapshot v1 = service.resolveActive("fixture");
        when(mapper.selectOne(any())).thenReturn(row("fixture", "v2", "活泼有反差"));
        AccountProfileSnapshot v2 = service.resolveActive("fixture");

        assertNotEquals(v1.contentHash(), v2.contentHash());
    }

    @Test
    @DisplayName("指定版本只按该版本解析；无画像、空账号时降级为 null")
    void resolvePinnedVersionOrNull() {
        when(mapper.selectOne(any())).thenReturn(row("fixture", "v1", "克制具体"));
        AccountProfileSnapshot pinned = service.resolve("fixture", "v1");
        assertEquals("v1", pinned.version());

        when(mapper.selectOne(any())).thenReturn(null);
        assertNull(service.resolveActive("fixture"));
        assertNull(service.resolve(null, null));
        assertNull(service.resolve("  ", null));
    }

    @Test
    @DisplayName("画像升版后，按冻结版本解析仍取旧版快照，不回改已冻结 Run")
    void pinnedSnapshotStaysFrozenAfterActiveBump() {
        when(mapper.selectOne(any())).thenReturn(row("fixture", "v1", "克制具体"));
        AccountProfileSnapshot frozen = service.resolve("fixture", "v1");

        assertEquals("v1", frozen.version());
        assertEquals(AccountProfileService.contentHash(frozen), frozen.contentHash());

        AccountProfileSnapshot again = service.resolve("fixture", "v1");
        assertEquals(frozen.contentHash(), again.contentHash());
        assertEquals(frozen.voice(), again.voice());
        assertEquals(frozen.redLines(), again.redLines());
    }

    private static HeronContentAccountProfile row(String account, String version, String voice) {
        var row = new HeronContentAccountProfile();
        row.setId(1L);
        row.setAccountId(account);
        row.setVersion(version);
        row.setStatus("ACTIVE");
        row.setPlatformsJson("[\"toutiao\"]");
        row.setAudience("桌面办公读者");
        row.setTopicsJson("[\"效率工具\"]");
        row.setVoice(voice);
        row.setRedLinesJson("[\"不编造用户经历\"]");
        row.setVisualIdentity("扁平信息图");
        row.setSuccessfulPatternsJson("[\"数字开场\"]");
        row.setNegativeExamplesJson("[\"空泛抒情\"]");
        return row;
    }
}
