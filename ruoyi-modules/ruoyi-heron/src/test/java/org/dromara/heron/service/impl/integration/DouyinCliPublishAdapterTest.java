package org.dromara.heron.service.impl.integration;

import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.service.impl.shared.publish.DouyinCliPublishAdapter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.time.LocalDateTime;
import org.dromara.heron.config.properties.HeronNewsProperties;
import org.dromara.heron.domain.PublishRequest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 命令行参数与 social-auto-upload 的 upload-video 契约对齐；契约变了这里先红。 */
@DisplayName("抖音命令行发布出口")
class DouyinCliPublishAdapterTest {

    @Test
    @DisplayName("upload-video 参数按 CLI 契约排列，路径走独立参数不拼 shell")
    void commandFollowsCliContract() {
        Path file = Path.of("data", "work", "final cut.mp4").toAbsolutePath();
        assertEquals(List.of("sau", "douyin", "upload-video", "--account", "heron",
                "--file", file.toString(), "--title", "标题 带空格", "--desc", "素材署名：作者 A / CC BY 4.0",
                "--tags", "数据看板,全球数据图鉴", "--declaration", "内容由AI生成"),
            DouyinCliPublishAdapter.command("sau", "heron", file, "标题 带空格",
                "素材署名：作者 A / CC BY 4.0", "数据看板,全球数据图鉴", "内容由AI生成"));
    }

    @Test
    @DisplayName("多行描述压成单行：换行变分号，署名前缀后不残留分号")
    void multiLineDescriptionIsFolded() {
        assertEquals(List.of("sau", "douyin", "upload-video", "--account", "heron",
                "--file", Path.of("video.mp4").toAbsolutePath().toString(), "--title", "标题",
                "--desc", "素材署名：作者 A（https://example.com/a）/ CC BY 4.0；作者 B / CC BY-SA 4.0",
                "--tags", "", "--declaration", ""),
            DouyinCliPublishAdapter.command("sau", "heron", Path.of("video.mp4"), "标题",
                "素材署名：\n作者 A（https://example.com/a）/ CC BY 4.0\n作者 B / CC BY-SA 4.0", "", ""));
    }

    @Test
    @DisplayName("话题含空白时发布前拒绝")
    void whitespaceTagIsRejected() {
        var properties = new HeronNewsProperties();
        properties.setPublishTags("数据 看板");
        var adapter = new DouyinCliPublishAdapter(properties);
        var error = assertThrows(HeronBusinessException.class, adapter::validate);
        assertTrue(error.getMessage().contains("publish-tags"));
    }

    @Test
    void uploadUsesTheAccountFrozenWithTheAttempt() {
        var properties = new HeronNewsProperties();
        properties.setPublishAccount("changed-config");
        var adapter = new DouyinCliPublishAdapter(properties);
        var request = new PublishRequest(1, 2, "标题", "a".repeat(64), LocalDateTime.now(), null, "approved-account");
        assertEquals("approved-account", adapter.targetAccount(request));
        properties.setPublishAccount("another-config");
        assertEquals("approved-account", adapter.targetAccount(request));
    }
}
