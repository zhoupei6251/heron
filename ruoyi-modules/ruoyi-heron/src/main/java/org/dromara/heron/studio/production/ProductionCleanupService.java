package org.dromara.heron.studio.production;

import org.dromara.heron.config.properties.HeronProductionProperties;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.enums.ProductionStatus;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * 过期尝试目录的只读候选清单；不删除文件，失败证据一律跳过。
 */
@Slf4j
@Service
public class ProductionCleanupService {

    private static final int MAX_CANDIDATES = 200;

    private final HeronProductionTaskMapper taskMapper;
    private final HeronProductionProperties properties;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired
    public ProductionCleanupService(HeronProductionTaskMapper taskMapper,
                                    HeronProductionProperties properties) {
        this(taskMapper, properties, Clock.systemUTC());
    }

    public ProductionCleanupService(HeronProductionTaskMapper taskMapper,
                                    HeronProductionProperties properties,
                                    Clock clock) {
        this.taskMapper = taskMapper;
        this.properties = properties;
        this.clock = clock;
    }

    /** 使用配置的保留天数（cleanup-retention-days）生成候选清单。 */
    public List<String> dryRun() {
        return dryRun(Duration.ofDays(properties.getCleanupRetentionDays()));
    }

    /**
     * 列出超过保留期、已取消任务的尝试目录，只读不删除。
     *
     * <p>扫描 {@code data/work/<产线>/<taskId>/a*} 与阶段 DAG 的 {@code stages}，跳过带
     * {@code .keep} 的目录；结果按路径排序，最多返回 200 条。
     *
     * @param retention 距今超过多久视为过期
     */
    public List<String> dryRun(Duration retention) {
        Path root = properties.getDataRoot().toAbsolutePath().normalize();
        Instant threshold = Instant.now(clock).minus(retention);
        List<String> candidates = new ArrayList<>();
        // 尝试目录按 biz_type 名分道，四条视频线各有自己的目录。
        for (ProductionBizType lane : ProductionBizType.videoLanes()) {
            Path laneRoot = root.resolve("work").resolve(lane.name());
            if (!Files.isDirectory(laneRoot, LinkOption.NOFOLLOW_LINKS)) {
                continue;
            }
            try (Stream<Path> taskDirectories = Files.list(laneRoot)) {
                taskDirectories
                    .filter(path -> Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS))
                    .filter(path -> path.getFileName().toString().chars().allMatch(Character::isDigit))
                    .forEach(taskDirectory -> collect(taskDirectory, threshold, root, candidates));
            } catch (IOException e) {
                log.warn("扫描清理候选失败 lane={} root={} reason={}", lane, laneRoot, e.getMessage());
                throw new IllegalStateException("扫描清理候选失败", e);
            }
        }
        candidates.sort(Comparator.naturalOrder());
        List<String> result = candidates.size() > MAX_CANDIDATES ? List.copyOf(candidates.subList(0, MAX_CANDIDATES)) : List.copyOf(candidates);
        log.debug("清理候选扫描完成 retention={} candidates={} truncated={}", retention, result.size(),
            candidates.size() > MAX_CANDIDATES);
        return result;
    }

    private void collect(Path taskDirectory, Instant threshold, Path root, List<String> candidates) {
        HeronProductionTask task = taskMapper.selectById(Long.parseLong(taskDirectory.getFileName().toString()));
        if (task == null || !ProductionStatus.cancelled.name().equals(task.getStatus())) {
            return;
        }
        try (Stream<Path> attempts = Files.list(taskDirectory)) {
            attempts
                .filter(path -> path.getFileName().toString().startsWith("a")
                    || "stages".equals(path.getFileName().toString()))
                .filter(path -> Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS))
                .filter(path -> !Files.exists(path.resolve(".keep"), LinkOption.NOFOLLOW_LINKS))
                .filter(path -> lastModifiedBefore(path, threshold))
                .map(path -> root.relativize(path).toString().replace('\\', '/'))
                .forEach(candidates::add);
        } catch (IOException e) {
            log.warn("扫描尝试目录失败 dir={} reason={}", taskDirectory.getFileName(), e.getMessage());
            throw new IllegalStateException("扫描尝试目录失败", e);
        }
    }

    private static boolean lastModifiedBefore(Path path, Instant threshold) {
        try {
            return Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toInstant().isBefore(threshold);
        } catch (IOException e) {
            return false;
        }
    }
}
