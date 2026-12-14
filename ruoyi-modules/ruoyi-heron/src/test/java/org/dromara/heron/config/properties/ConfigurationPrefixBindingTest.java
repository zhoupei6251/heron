package org.dromara.heron.config.properties;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 部署配置不得出现「没人读」的键：yml 里每个 {@code heron.*} 键都必须被某个
 * {@code @ConfigurationProperties} 前缀、{@code ${...}} 占位符或 {@code "heron."} 字面量覆盖。
 *
 * <p>前缀被改错时 Spring 不报错，只会静默回落默认值（例如开关全关），编译与单测都发现不了；
 * 包改名时 {@code heron.content.strategy-*} 就曾被误改成 {@code heron.intake.strategy-*}。
 * 反过来「前缀在 yml 里没有键」是允许的：很多配置只用类内默认值。
 */
@DisplayName("部署配置中的 heron.* 键都有代码读取")
class ConfigurationPrefixBindingTest {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{(heron\\.[a-z0-9.\\-]+)");
    private static final Pattern LITERAL = Pattern.compile("\"(heron\\.[a-z0-9.\\-]+)");
    /** 模块测试的工作目录是模块根；ruoyi-admin 的环境配置与之同仓。 */
    private static final Path ADMIN_RESOURCES = Path.of("../../ruoyi-admin/src/main/resources");

    @Test
    void everyYamlKeyIsReadByCode() throws IOException {
        Set<String> readers = readers();
        Set<String> orphans = new TreeSet<>();
        for (Resource yaml : yamlFiles()) {
            for (String key : keys(yaml)) {
                if (key.startsWith("heron.") && !covered(key, readers)) {
                    orphans.add(key + "  @ " + yaml.getFilename());
                }
            }
        }
        assertThat(orphans).as("这些键没有任何代码读取（前缀改错或配置已废弃）").isEmpty();
    }

    private static boolean covered(String key, Set<String> readers) {
        String normalized = key.replaceAll("\\[\\d+]", "");
        return readers.stream().anyMatch(r -> normalized.equals(r) || normalized.startsWith(r + "."));
    }

    private static Set<String> readers() throws IOException {
        Set<String> readers = new HashSet<>();
        for (JavaClass type : new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("org.dromara.heron")) {
            if (type.isAnnotatedWith(ConfigurationProperties.class)) {
                ConfigurationProperties annotation = type.reflect().getAnnotation(ConfigurationProperties.class);
                readers.add(annotation.prefix().isEmpty() ? annotation.value() : annotation.prefix());
            }
        }
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                String source = Files.readString(file);
                for (Pattern pattern : List.of(PLACEHOLDER, LITERAL)) {
                    Matcher matcher = pattern.matcher(source);
                    while (matcher.find()) {
                        readers.add(matcher.group(1).replaceAll("[.\\-]+$", ""));
                    }
                }
            }
        }
        return readers;
    }

    private static List<Resource> yamlFiles() throws IOException {
        List<Resource> files = new ArrayList<>();
        files.add(new ClassPathResource("heron-production.yml"));
        if (Files.isDirectory(ADMIN_RESOURCES)) {
            try (Stream<Path> admin = Files.list(ADMIN_RESOURCES)) {
                admin.filter(p -> p.getFileName().toString().matches("application.*\\.ya?ml"))
                    .sorted().forEach(p -> files.add(new FileSystemResource(p)));
            }
        }
        return files;
    }

    /** ruoyi-admin 的 yml 含 Maven 资源过滤占位符 {@code @x@}，构建前不是合法 YAML，先替换成普通值。 */
    private static Set<String> keys(Resource yaml) throws IOException {
        String text = yaml.getContentAsString(StandardCharsets.UTF_8).replaceAll("@[\\w.\\-]+@", "filtered");
        Resource filtered = new ByteArrayResource(text.getBytes(StandardCharsets.UTF_8), yaml.getFilename());
        Set<String> keys = new HashSet<>();
        for (PropertySource<?> source : new YamlPropertySourceLoader().load(yaml.getFilename(), filtered)) {
            if (source instanceof EnumerablePropertySource<?> enumerable) {
                keys.addAll(List.of(enumerable.getPropertyNames()));
            }
        }
        return keys;
    }
}
