package org.dromara.heron.video.pipeline;

import org.dromara.heron.api.IVideoScriptAuthor;
import org.dromara.heron.domain.EditorialStory;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.intake.research.EditorialReviewer;
import org.dromara.heron.video.evidence.dataset.DatasetFetchService;
import org.dromara.heron.video.evidence.dataset.DatasetScriptAuthor;
import org.dromara.heron.video.pipeline.VideoProductionPipeline.ReviewOutcome;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

/** 文稿与证据对照审稿，表达问题最多定向改稿并复审一次。 */
final class VideoScriptReviewStage {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final DatasetScriptAuthor datasetAuthor;
    private final EditorialReviewer reviewer;

    VideoScriptReviewStage(DatasetScriptAuthor datasetAuthor, EditorialReviewer reviewer) {
        this.datasetAuthor = datasetAuthor;
        this.reviewer = reviewer;
    }

    /** 审稿发现表达与事实矛盾时定向改一次；改完还不合格就退出，不无限重试。 */
    ReviewOutcome reviewScript(ProductionRunVo run, String scriptJson, String basisJson,
                               DatasetFetchService.Result datasetFetched,
                               String hookType, JsonNode trend, EditorialStory story,
                               IVideoScriptAuthor repairer,
                               String reviewKind) {
        EditorialReviewer.Verdict verdict = review(run, scriptJson, basisJson, story, reviewKind);
        if (!verdict.blocked()) {
            return reviewed(scriptJson, verdict, 0, reviewKind, hookType);
        }
        // 证据不够：改稿救不了。把核不住的断言删掉只会得到一条没有信息量的稿子，
        // 那不是自愈是降级凑数。这类失败交给槽位层换选题。
        if (verdict.evidenceProblem()) {
            throw reviewBlocked(verdict, "证据不足以支持核心断言");
        }
        // 文案跑在证据前面（夸大、因果、时态）：改一轮再说
        String repaired = scriptJson;
        String repairedHook = hookType;
        if (datasetFetched == null) {
            repaired = repairer.repair(run, scriptJson, verdict.blockingNotes());
        } else {
            // 趋势稿改稿必须带着判定一起改，否则修完方向词又跑回机器结论之外
            DatasetScriptAuthor.Result result = trend == null
                ? datasetAuthor.repair(run, datasetFetched.json(), scriptJson, verdict.blockingNotes(), story)
                : datasetAuthor.repairTrend(run, datasetFetched.json(), JSON.writeValueAsString(trend),
                    scriptJson, verdict.blockingNotes());
            repaired = result.script();
            repairedHook = result.hookType();
        }
        EditorialReviewer.Verdict again = review(run, repaired, basisJson, story, reviewKind);
        if (again.blocked()) {
            throw reviewBlocked(again, "改稿后仍未通过");
        }
        return reviewed(repaired, again, 1, reviewKind, repairedHook);
    }

    private EditorialReviewer.Verdict review(ProductionRunVo run, String scriptJson, String basisJson,
                                     EditorialStory story, String reviewKind) {
        return "evidence-review".equals(reviewKind)
            ? reviewer.reviewEvidence(run, scriptJson, basisJson)
            : reviewer.review(run, scriptJson, basisJson, story);
    }

    private ReviewOutcome reviewed(String script, EditorialReviewer.Verdict verdict,
                                   int attempts, String reviewKind, String hookType) {
        ReviewOutcome outcome = new ReviewOutcome();
        outcome.script = script;
        outcome.hookType = hookType;
        outcome.record = verdict.toRecord(attempts, reviewKind, LocalDateTime.now(ZoneOffset.UTC));
        return outcome;
    }

    /**
     * 审稿没过：用 code 把「换选题能救」和「改稿能救」分开。
     * 槽位层据此决定重试还是放弃，不必再解析自然语言。
     *
     * <p>message 带上 coreFacts 与问题条目：审稿失败不会留下可发布的版本记录，
     * 日志是唯一的现场，看不出是哪一档失败就没法判断该改稿还是换选题。
     */
    private static HeronBusinessException reviewBlocked(EditorialReviewer.Verdict verdict, String what) {
        String code = verdict.unverifiable() ? "editorial_review_unverifiable"
            : verdict.evidenceProblem() ? "editorial_review_unsupported"
            : "editorial_review_blocked";
        String facts = verdict.coreFacts() == null ? "未标注" : verdict.coreFacts();
        return new HeronBusinessException(409, code,
            what + "（coreFacts=" + facts + "）：" + String.join("；", verdict.blockingNotes()));
    }

    /** 新闻文稿证据审稿依据：只给抓到的证据片段与出处，不给模型自述。 */
    static String evidenceQuotes(JsonNode input) {
        ArrayNode quotes = JsonNodeFactory.instance.arrayNode();
        for (JsonNode item : input.path("evidence").path("items")) {
            ObjectNode quote = quotes.addObject();
            quote.put("title", item.path("title").asString(""));
            quote.put("summary", item.path("summary").asString(""));
            quote.put("sourceUrl", item.path("sourceUrl").asString(""));
            quote.put("fetchedAt", item.path("fetchedAt").asString(""));
        }
        return quotes.toString();
    }
}
