package org.dromara.heron.content.article.application;

import org.dromara.heron.content.topic.TopicReservationService;
import org.dromara.heron.domain.HeronArticleProject;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.persistence.mapper.HeronArticleProjectMapper;
import org.dromara.heron.persistence.mapper.HeronArticleRunMapper;
import org.dromara.heron.persistence.mapper.HeronArticleVersionMapper;
import org.dromara.heron.support.HeronMysqlTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * 项目行锁的真库验证：第二个启动请求必须等第一个提交后看到 RUNNING。
 *
 * <p>Mock 一个 lockById 只能证明“我调用了它”，证明不了 MySQL 真的阻塞；
 * 这条链失效时，两个 V3 Run 会同时启动，版本号与执行归属都会撞车。
 */
@Tag("mysql")
@DisplayName("图文项目启动锁：并发请求只有一个能通过状态检查")
class ArticleProjectLockMysqlTest extends HeronMysqlTestSupport {

    private static final long PROJECT_ID = 9_001L;
    private static final long ACTOR = 3L;

    @Autowired private HeronArticleProjectMapper projects;
    @Autowired private HeronArticleRunMapper runs;
    @Autowired private HeronArticleVersionMapper versions;
    @Autowired private TransactionTemplate transactions;

    private ArticleProjectService service;

    @BeforeEach
    void setUp() {
        resetSchema();
        service = new ArticleProjectService(projects, runs, versions, mock(TopicReservationService.class));
        jdbc.update("""
            INSERT INTO heron_article_project
              (id,line,account_id,title,status,project_config,revision,create_by,create_time,update_by,update_time)
            VALUES (?,?,?,?,?,?,?,?,?,?,?)
            """, PROJECT_ID, "ARTICLE", "tech", "并发锁测试项目", "DRAFT", "{}", 0, ACTOR,
            LocalDateTime.now(ZoneOffset.UTC), ACTOR, LocalDateTime.now(ZoneOffset.UTC));
    }

    @Override
    protected void extendSchema(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS heron_article_project");
            statement.execute("""
                CREATE TABLE heron_article_project (
                  id                bigint       NOT NULL,
                  line              varchar(24)  NOT NULL DEFAULT 'ARTICLE',
                  topic_id          bigint       NULL,
                  account_id        varchar(64)  NOT NULL,
                  angle_hash        char(64)     CHARACTER SET ascii COLLATE ascii_bin NULL,
                  title             varchar(300) NOT NULL,
                  status            varchar(24)  NOT NULL DEFAULT 'DRAFT',
                  latest_version_id bigint       NULL,
                  legacy_work_id    bigint       NULL,
                  project_config    json         NULL,
                  topic_snapshot_id bigint       NULL,
                  topic_decision_id bigint       NULL,
                  topic_reservation_id bigint    NULL,
                  revision          bigint       NOT NULL DEFAULT 0,
                  create_dept       bigint       NULL,
                  create_by         bigint       NULL,
                  create_time       datetime(3)  NOT NULL,
                  update_by         bigint       NULL,
                  update_time       datetime(3)  NOT NULL,
                  PRIMARY KEY (id),
                  UNIQUE KEY uk_article_project_legacy_work (legacy_work_id),
                  UNIQUE KEY uk_article_project_business (line, account_id, topic_id, angle_hash)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
                """);
        }
    }

    @Test
    void secondLockWaitsForFirstCommitAndSeesRunning() throws Exception {
        CountDownLatch firstLocked = new CountDownLatch(1);
        CountDownLatch secondStarted = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> first = pool.submit(() -> transactions.execute(status -> {
                HeronArticleProject project = service.lockForRun(PROJECT_ID, ACTOR, false);
                firstLocked.countDown();
                await(secondStarted);
                sleep(300);
                project.setStatus("RUNNING");
                projects.updateById(project);
                return null;
            }));
            assertThat(firstLocked.await(5, TimeUnit.SECONDS)).isTrue();

            Future<HeronArticleProject> second = pool.submit(() -> transactions.execute(status -> {
                secondStarted.countDown();
                long start = System.nanoTime();
                HeronArticleProject project = service.lockForRun(PROJECT_ID, ACTOR, false);
                long elapsedMillis = (System.nanoTime() - start) / 1_000_000;
                // 锁真的阻塞过：不是读到 A 未提交的 DRAFT。
                assertThat(elapsedMillis).isGreaterThanOrEqualTo(200);
                return project;
            }));

            first.get(10, TimeUnit.SECONDS);
            HeronArticleProject after = second.get(10, TimeUnit.SECONDS);
            assertThat(after.getStatus()).isEqualTo("RUNNING");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void lockStillRejectsOtherOwnersProject() {
        assertThatThrownBy(() -> transactions.execute(status -> {
            service.lockForRun(PROJECT_ID, 99L, false);
            return null;
        }))
            .isInstanceOf(HeronBusinessException.class)
            .hasMessageContaining("不存在");
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("等待测试闸超时");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("测试线程被中断", e);
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
