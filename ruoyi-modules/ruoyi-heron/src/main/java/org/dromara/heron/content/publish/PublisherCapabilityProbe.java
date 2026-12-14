package org.dromara.heron.content.publish;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.config.properties.ArticlePublishProperties;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/**
 * 启动时检查发布能力，不通过只标记 DOWN，不让整个应用启动失败。
 *
 * <p>检查项：profile 文件、worker 脚本、Node、Playwright 包、Chromium 可执行文件。
 * 真实发布仍会在每次提交前重新检查 profile 和回执，不能只依赖启动自检。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PublisherCapabilityProbe implements ApplicationRunner {

    private static final String PLAYWRIGHT_CHECK = """
        const { chromium } = require('playwright');
        const fs = require('fs');
        process.exit(fs.existsSync(chromium.executablePath()) ? 0 : 1);
        """;

    private final ArticlePublishProperties publish;
    private final HeronProductionProperties production;

    private volatile boolean ready;
    private volatile String detail = "尚未检查";

    @Override
    public void run(ApplicationArguments args) {
        refresh();
    }

    public void refresh() {
        String problem = inspect();
        if (problem == null) {
            ready = true;
            detail = "ready";
            log.info("发布能力自检通过 live={} profile={}", publish.isLiveEnabled(), publish.getBrowserProfileConfig());
        } else {
            ready = false;
            detail = problem;
            log.error("发布能力自检未通过: {}", problem);
        }
    }

    public boolean isReady() {
        return ready;
    }

    public String detail() {
        return detail;
    }

    private String inspect() {
        Path profile = publish.getBrowserProfileConfig() == null ? null : Path.of(publish.getBrowserProfileConfig());
        Path script = publish.getScript() == null ? null : Path.of(publish.getScript());
        if (profile == null || !Files.isRegularFile(profile) || !Files.isReadable(profile)) {
            return "browser profile 不存在或不可读: " + profile;
        }
        if (script == null || !Files.isRegularFile(script) || !Files.isReadable(script)) {
            return "发布脚本不存在或不可读: " + script;
        }
        Path login = publish.getLoginScript() == null ? null : Path.of(publish.getLoginScript());
        if (login == null || !Files.isRegularFile(login) || !Files.isReadable(login)) {
            return "人工登录脚本不存在或不可读: " + login;
        }
        Path scriptDir = script.toAbsolutePath().getParent();
        if (scriptDir == null) scriptDir = Path.of("").toAbsolutePath();
        String node = production.getNode() == null ? "node" : production.getNode();
        String nodeProblem = run(scriptDir, 5, node, "--version");
        if (nodeProblem != null) return "Node 不可用: " + nodeProblem;
        String playwrightProblem = run(scriptDir, 15, node, "-e", PLAYWRIGHT_CHECK);
        if (playwrightProblem != null) return "Playwright/Chromium 不可用: " + playwrightProblem;
        return null;
    }

    /** 返回 null 表示成功；否则返回可读的失败原因。 */
    private static String run(Path directory, int timeoutSeconds, String... command) {
        Process process = null;
        try {
            process = new ProcessBuilder(command).directory(directory.toFile())
                .redirectErrorStream(true).start();
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return "执行超时（" + timeoutSeconds + "s）";
            }
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
            if (process.exitValue() == 0) return null;
            return output.isBlank() ? "exit " + process.exitValue() : output;
        } catch (IOException e) {
            return e.getClass().getSimpleName();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "执行中断";
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
        }
    }
}
