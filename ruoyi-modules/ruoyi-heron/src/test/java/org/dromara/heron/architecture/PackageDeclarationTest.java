package org.dromara.heron.architecture;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 目录即包名：移动文件后忘记改 package 声明，编译可能仍然通过，
 * 但 ArchUnit 会按旧包名分析，边界规则会悄悄失效。这里用源码路径兜底。
 */
class PackageDeclarationTest {

    private static final Pattern PACKAGE = Pattern.compile("(?m)^package\\s+([\\w.]+);");
    private static final List<Path> SOURCE_ROOTS = List.of(
        Path.of("src/main/java"),
        Path.of("src/test/java"));

    @Test
    void everyJavaFileDeclaresThePackageOfItsDirectory() throws IOException {
        List<String> mismatches = new ArrayList<>();
        for (Path root : SOURCE_ROOTS) {
            if (!Files.isDirectory(root)) {
                continue;
            }
            try (Stream<Path> files = Files.walk(root)) {
                files.filter(path -> path.toString().endsWith(".java"))
                    .forEach(path -> check(root, path, mismatches));
            }
        }
        assertThat(mismatches).isEmpty();
    }

    private static void check(Path root, Path file, List<String> mismatches) {
        String expected = root.relativize(file.getParent()).toString().replace('\\', '.').replace('/', '.');
        String source;
        try {
            source = Files.readString(file);
        } catch (IOException e) {
            mismatches.add(file + " 读取失败: " + e.getMessage());
            return;
        }
        Matcher matcher = PACKAGE.matcher(source);
        if (!matcher.find()) {
            mismatches.add(file + " 缺少 package 声明，期望 " + expected);
            return;
        }
        String declared = matcher.group(1);
        if (!expected.equals(declared)) {
            mismatches.add(file + " 声明 " + declared + "，期望 " + expected);
        }
    }
}
