package org.dromara.heron.video.pipeline;

import org.dromara.heron.video.media.BgmCatalog;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

/**
 * 回归：director.main 因 voice_script_hook_mismatch 失败后重试，同一工作目录已冻结 creative-bgm.mp3，
 * 旧实现 Files.copy 不带 REPLACE_EXISTING 直接抛 IOException 并误报 creative_music_unreadable。
 */
class VideoDirectorRetryMusicLockRegressionTest {

    @Test
    void freezingSameMusicTwiceInSameWorkDirReplacesInsteadOfFailing() throws Exception {
        Path work = Files.createTempDirectory("heron-retry-music-");
        Path source = Files.write(work.resolve("catalog-one-person-thinking.mp3"), new byte[] {1, 2, 3});
        var track = new BgmCatalog.Track("one-person-thinking", source.toString(), 10,
            Set.of(), Set.of(), Set.of(), "catalog", "preview+publish", "preview-only");
        var pick = new BgmCatalog.Pick(track, source, "test", Map.of());

        var first = assertDoesNotThrow(() -> VideoDeliveryOrchestrator.lockCreativeMusic(work, pick));
        Files.write(first.file(), new byte[] {9, 9});
        var second = assertDoesNotThrow(() -> VideoDeliveryOrchestrator.lockCreativeMusic(work, pick));

        assertArrayEquals(new byte[] {1, 2, 3}, Files.readAllBytes(second.file()));
    }
}
