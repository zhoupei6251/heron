package org.dromara.heron.article.pipeline;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 回归：真实 run 的 editorial.plan 连续三轮只报「cover_brief 的 promise/visual/avoid 不合规」，
 * 根因是 cover_brief 已存在时 freezeCoverBrief 直接返回、校验又不给字段明细。
 * 现在每次校验前先归一，且非法字段能被逐项定位。
 */
class ArticlePlannerCoverBriefRegressionTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void invalidExistingCoverBriefIsNormalizedBeforeValidation() {
        ObjectNode plan = (ObjectNode) JSON.readTree("""
            {
              "promise": "读完能判断 GPT-6.3 Astra 是否值得升级",
              "image_intents": [
                {"query": "invalid", "note": "太短"},
                {"query": "gpt astra interface", "note": "合法候选"}
              ],
              "cover_brief": {
                "promise": "短",
                "visual": "GPT-6.3 Astra 发布现场照片",
                "avoid": ""
              }
            }
            """);

        ArticlePlanner.freezeCoverBrief(plan);

        var brief = plan.path("cover_brief");
        assertEquals("读完能判断 GPT-6.3 Astra 是否值得升级", brief.path("promise").asString());
        assertEquals("gpt astra interface", brief.path("visual").asString());
        assertEquals(ArticlePlanner.DEFAULT_COVER_AVOID, brief.path("avoid").asString());
        List<String> issues = new ArrayList<>();
        ArticlePlanner.collectCoverBrief(brief, issues);
        assertTrue(issues.isEmpty(), "归一后必须直接通过 cover_brief 校验：" + issues);

        String once = plan.toString();
        ArticlePlanner.freezeCoverBrief(plan);
        assertEquals(once, plan.toString(), "归一必须幂等");
    }

    @Test
    void validCoverBriefIsKeptAndMissingFallsBackToPlanFields() {
        ObjectNode valid = (ObjectNode) JSON.readTree("""
            {"cover_brief": {"promise": "看懂这次更新与普通用户的关系",
              "visual": "ai phone upgrade", "avoid": "不出现品牌官方标志"}}
            """);
        ArticlePlanner.freezeCoverBrief(valid);
        assertEquals("ai phone upgrade", valid.path("cover_brief").path("visual").asString());

        ObjectNode missing = (ObjectNode) JSON.readTree("""
            {"promise": "这项政策会影响每个人的每月支出", "image_intents": []}
            """);
        ArticlePlanner.freezeCoverBrief(missing);
        assertEquals("这项政策会影响每个人的每月支出", missing.path("cover_brief").path("promise").asString());
        assertEquals(ArticlePlanner.DEFAULT_COVER_VISUAL, missing.path("cover_brief").path("visual").asString());
        assertTrue(missing.path("cover_brief").path("avoid").asString().length() >= 8);
        List<String> issues = new ArrayList<>();
        ArticlePlanner.collectCoverBrief(missing.path("cover_brief"), issues);
        assertTrue(issues.isEmpty(), "缺省场景兜底后必须通过：" + issues);
    }

    @Test
    void collectCoverBriefNamesEachBadField() {
        ObjectNode bad = (ObjectNode) JSON.readTree("""
            {"promise": "短", "visual": "太多 个 词 在 这里 了", "avoid": "短"}
            """);
        List<String> issues = new ArrayList<>();
        ArticlePlanner.collectCoverBrief(bad, issues);
        assertEquals(3, issues.size());
        assertTrue(issues.stream().anyMatch(issue -> issue.contains("cover_brief.promise")), issues.toString());
        assertTrue(issues.stream().anyMatch(issue -> issue.contains("cover_brief.visual")), issues.toString());
        assertTrue(issues.stream().anyMatch(issue -> issue.contains("cover_brief.avoid")), issues.toString());
    }
}
