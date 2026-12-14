package org.dromara.heron.video.pipeline;

import org.dromara.heron.video.media.ReferenceCardService;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.dromara.heron.video.director.ShotRenderTools;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.persistence.mapper.HeronReferenceCardMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 用已迁移并预置旧货架的本地开发库检验真实 MyBatis 查询；测试数据整笔回滚。 */
@Tag("mysql")
@EnabledIfEnvironmentVariable(named = "HERON_REFERENCE_CARD_TEST_PASSWORD", matches = ".+")
class ReferenceCardMysqlReadTest {

    @Test
    void preservesLegacyIdsAndSummariesAndExcludesDraftsAndRetiredCards() throws Exception {
        var source = new UnpooledDataSource("com.mysql.cj.jdbc.Driver",
            "jdbc:mysql://127.0.0.1:3307/heron_dev?allowPublicKeyRetrieval=true&sslMode=DISABLED",
            System.getenv().getOrDefault("HERON_REFERENCE_CARD_TEST_USER", "root"),
            System.getenv("HERON_REFERENCE_CARD_TEST_PASSWORD"));
        var configuration = new MybatisConfiguration();
        configuration.setEnvironment(new Environment("heron_dev", new JdbcTransactionFactory(), source));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(HeronReferenceCardMapper.class);
        var factory = new MybatisSqlSessionFactoryBuilder().build(configuration);
        try (var session = factory.openSession(false)) {
            var cards = new ReferenceCardService(session.getMapper(HeronReferenceCardMapper.class));
            var initial = cards.loadShelf();
            var legacy = ShotRenderTools.candidates(Path.of("../../data/creative-knowledge"));
            assertEquals(199, legacy.size());
            assertEquals(legacy, ShotRenderTools.databaseCandidates(initial).stream()
                .filter(card -> !card.id().startsWith("reference-card/")).toList());

            for (String state : new String[] {"adapted", "retired", "raw", "deleted"}) {
                addFixture(session.getConnection(), state);
            }
            session.clearCache();
            var updated = cards.loadShelf();
            assertEquals(initial.size() + 1, updated.size());
            var tools = new ShotRenderTools(null, null, Map.of(), "", "", "test", null, null, updated);
            assertTrue(tools.readReferenceCard("reference-card/9223372036854775807").contains("调和正文"));
            assertFalse(updated.containsKey("reference-card/9223372036854775806"));
            assertFalse(updated.containsKey("camera/mysql-retired"));
            assertFalse(updated.containsKey("camera/mysql-deleted"));
            assertThrows(HeronBusinessException.class, () -> tools.readReferenceCard("reference-card/9223372036854775806"));
            session.rollback(true);
        }
    }

    private static void addFixture(java.sql.Connection connection, String state) throws Exception {
        long id = Long.MAX_VALUE - switch (state) { case "adapted" -> 0; case "raw" -> 1; case "retired" -> 2; default -> 3; };
        try (var insert = connection.prepareStatement("""
            INSERT INTO heron_reference_card
                (id, card_key, source_repo, source_path, title, status, raw_body, adapted_body, legacy_card_id, del_flag)
            VALUES (?, ?, 'test', 'temporary', '测试卡', ?, '原文', ?, ?, ?)
            """)) {
            insert.setLong(1, id);
            insert.setString(2, "test/mysql-reference-shelf-" + state);
            insert.setString(3, "deleted".equals(state) ? "raw" : state);
            insert.setString(4, "adapted".equals(state) ? "调和正文" : null);
            insert.setString(5, state.equals("deleted") || state.equals("retired") ? "camera/mysql-" + state : null);
            insert.setString(6, "deleted".equals(state) ? "1" : "0");
            assertEquals(1, insert.executeUpdate());
        }
    }
}
