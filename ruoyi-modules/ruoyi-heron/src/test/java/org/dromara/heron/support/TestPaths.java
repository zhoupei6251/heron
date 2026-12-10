package org.dromara.heron.support;

import java.nio.file.Path;

/**
 * 真渲染测试的落点：全仓库只在这里定义一次，默认是 git 忽略的 {@code data/it-render}，
 * 用 {@code -Dheron.test.render-root=<目录>} 覆盖，以后要分「测试输出 / 手工验收」只改这一处。
 */
public final class TestPaths {

    private TestPaths() { }

    public static Path renderRoot() {
        String override = System.getProperty("heron.test.render-root", "").strip();
        return override.isEmpty()
            ? Path.of("..", "..", "data", "it-render").toAbsolutePath().normalize()
            : Path.of(override).toAbsolutePath().normalize();
    }
}
