package org.dromara.heron.video.pipeline;

import org.dromara.heron.config.properties.HeronProductionProperties;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.api.IVideoScriptAuthor;
import org.dromara.heron.video.evidence.dataset.DatasetScriptAuthor;
import org.dromara.heron.video.evidence.knowledge.KnowledgeScriptAuthor;
import org.dromara.heron.video.evidence.trend.TrendAnalysis;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Vibe 统一队列下的<strong>证据来源适配器</strong>：按冻结快照中的证据类型跑取证、写稿评审与附加闸，
 * 再进入同一 {@link VideoProductionPipeline} 创意交付。
 *
 * <p>创意引擎开启后新任务只入 {@link ProductionBizType#vibe_video} 队列；本类由
 * {@link VideoProductionPipeline#vibeVideo()} 调用，不是四条并列产品线。
 *
 * @param video           共享视频生产管线
 * @param articleAuthor   新闻文稿证据写稿
 * @param knowledgeAuthor 知识包证据写稿
 * @param datasetAuthor   数据/趋势证据写稿
 * @param properties      生产配置
 */
@Slf4j
public record VideoLanePipelines(VideoProductionPipeline video, IVideoScriptAuthor articleAuthor,
                          KnowledgeScriptAuthor knowledgeAuthor, DatasetScriptAuthor datasetAuthor,
                          HeronProductionProperties properties) {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** 同一内容处理供统一队列及排空期间的旧执行器复用。 */
    ProductionResultVo execute(ProductionRunVo run, ProductionBizType source, VideoProductionPipeline.LaneInput input) {
        log.info("视频执行开始 taskId={} source={} attempt={}", run.taskId(), source, run.attemptNo());
        long began = System.nanoTime();
        Prepared prepared = prepare(run, source, input);
        Validated validated = validate(run, prepared);
        ProductionResultVo result = video.deliver(run, prepared.lane(), prepared.review(), validated.script(),
            prepared.data(), prepared.trend(), validated.citations());
        log.info("视频执行完成 taskId={} source={} gates={} costMs={}", run.taskId(), source,
            prepared.lane().gates().size(), (System.nanoTime() - began) / 1_000_000);
        return result;
    }

    /**
     * 写稿与审稿：只产出候选稿与审稿记录，证据/引用闸延迟到 evidence.check。
     *
     * @param run    当前 Run
     * @param source 冻结证据来源
     * @return 可持久化的阶段结果
     */
    Prepared prepare(ProductionRunVo run, ProductionBizType source) {
        return prepare(run, source, video.beginStage(run, source));
    }

    private Prepared prepare(ProductionRunVo run, ProductionBizType source, VideoProductionPipeline.LaneInput input) {
        return switch (source) {
            case news_explainer -> newsExplainer(run, input);
            case data_board -> dataBoard(run, input);
            case trend_insight -> trendInsight(run, input);
            case knowledge_explainer -> knowledgeExplainer(run, input);
            default -> throw new HeronBusinessException(409, "news_line_conflict", "不支持的视频证据来源：" + source);
        };
    }

    /**
     * 证据与引用闸：校验候选稿、落闸并生成引用清单；可重复执行，不改写稿件。
     *
     * @param run      当前 Run
     * @param prepared 写稿阶段结果
     * @return 校验后的稿件与引用清单
     */
    Validated validate(ProductionRunVo run, Prepared prepared) {
        var lane = prepared.lane();
        var data = prepared.data();
        var script = VideoProductionPipeline.validateDraft(lane, prepared.review(), data);
        String citations = null;
        if (prepared.source() == ProductionBizType.trend_insight) {
            lane.gates().add(ProductionGates.trendGate(prepared.trend(), script, data.dataset()));
        }
        if (prepared.source() == ProductionBizType.knowledge_explainer) {
            var pack = video.knowledgePack(lane.snapshot());
            citations = pack.citationsJson(VideoProductionPipeline.sceneRefs(script));
            lane.gates().add(VideoProductionPipeline.citationGate(script, citations, pack,
                properties.getKnowledgeVerbatimMaxChars()));
        }
        return new Validated(script, citations);
    }

    private Prepared newsExplainer(ProductionRunVo run, VideoProductionPipeline.LaneInput input) {
        if (!properties.isArticleEnabled()) {
            throw new HeronBusinessException(409, "article_disabled", "文稿解说线未启用");
        }
        var review = video.reviewScript(run, articleAuthor.author(run), VideoProductionPipeline.evidenceQuotes(input.snapshot()),
            null, null, null, null, articleAuthor, "evidence-review");
        return new Prepared(ProductionBizType.news_explainer, input, review, null, null);
    }

    private Prepared dataBoard(ProductionRunVo run, VideoProductionPipeline.LaneInput input) {
        var data = video.fetchData(run, input);
        var draft = datasetAuthor.author(run, data.fetched().json(), data.digest(), data.story());
        var review = video.reviewScript(run, draft.script(), data.dataset().path("facts").toString(), data.fetched(),
            draft.hookType(), null, data.story(), null, "editorial-review");
        return new Prepared(ProductionBizType.data_board, input, review, data, null);
    }

    private Prepared trendInsight(ProductionRunVo run, VideoProductionPipeline.LaneInput input) {
        var data = video.fetchData(run, input);
        var trend = TrendAnalysis.analyze(data.dataset());
        var draft = datasetAuthor.authorTrend(run, data.fetched().json(), JSON.writeValueAsString(trend), data.digest());
        var review = video.reviewScript(run, draft.script(), data.dataset().path("facts").toString(), data.fetched(),
            draft.hookType(), trend, data.story(), null, "editorial-review");
        return new Prepared(ProductionBizType.trend_insight, input, review, data, trend);
    }

    private Prepared knowledgeExplainer(ProductionRunVo run, VideoProductionPipeline.LaneInput input) {
        var pack = video.knowledgePack(input.snapshot());
        var entries = pack.require(VideoProductionPipeline.selecteds(input.snapshot()));
        var review = video.reviewScript(run, knowledgeAuthor.author(run), pack.evidenceJson(entries),
            null, null, null, null, knowledgeAuthor, "knowledge-review");
        return new Prepared(ProductionBizType.knowledge_explainer, input, review, null, null);
    }

    /** 写稿阶段结果：稿件在 {@code review.script} 里，大文件仍由后续阶段落盘。 */
    record Prepared(ProductionBizType source, VideoProductionPipeline.LaneInput lane,
                    VideoProductionPipeline.ReviewOutcome review, VideoProductionPipeline.DataInput data, JsonNode trend) { }

    /** 证据闸结果：校验后的稿件与引用清单。 */
    record Validated(JsonNode script, String citations) { }

    ProductionResultVo newsExplainer(ProductionRunVo run) {
        return execute(run, ProductionBizType.news_explainer, video.begin(run, ProductionBizType.news_explainer));
    }

    ProductionResultVo dataBoard(ProductionRunVo run) {
        return execute(run, ProductionBizType.data_board, video.begin(run, ProductionBizType.data_board));
    }

    ProductionResultVo trendInsight(ProductionRunVo run) {
        return execute(run, ProductionBizType.trend_insight, video.begin(run, ProductionBizType.trend_insight));
    }

    ProductionResultVo knowledgeExplainer(ProductionRunVo run) {
        return execute(run, ProductionBizType.knowledge_explainer, video.begin(run, ProductionBizType.knowledge_explainer));
    }
}
