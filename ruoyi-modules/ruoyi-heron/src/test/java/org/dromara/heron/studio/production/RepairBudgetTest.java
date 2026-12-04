package org.dromara.heron.studio.production;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RepairBudgetTest {

    @Test
    void theSameCharacterCountCostsFourTimesMoreInChinese() {
        // 这条就是口径修复本身：字符数相同，中文占的预算远大于英文代码。
        // 按字符设限时两者等价，等于让中文内容偷偷多用四倍上下文。
        int chinese = RepairBudget.tokens("字".repeat(1_000));
        int ascii = RepairBudget.tokens("x".repeat(1_000));
        assertEquals(1_000, chinese, "CJK 一个字符算一个 token");
        assertEquals(250, ascii, "ASCII 四个字符算一个 token");
        assertEquals(4, chinese / ascii);
    }

    @Test
    void mixedTextAddsEachScriptSeparately() {
        assertEquals(4, RepairBudget.tokens("春天来了"));
        assertEquals(1, RepairBudget.tokens("abcd"));
        assertEquals(2, RepairBudget.tokens("abcde"), "ASCII 向上取整");
        assertEquals(6, RepairBudget.tokens("春天来了abcde"));
    }

    @Test
    void emptyTextCostsNothing() {
        assertEquals(0, RepairBudget.tokens(null));
        assertEquals(0, RepairBudget.tokens(""));
    }

    @Test
    void budgetTiersKeepTheirOrder() {
        int flat = RepairBudget.RUNTIME_BASE_TOKENS + CreativeSceneCompiler.runtimeTokens("2d");
        int spatial = RepairBudget.RUNTIME_BASE_TOKENS + CreativeSceneCompiler.runtimeTokens("3d");
        assertTrue(spatial > flat, "三维档要高于二维：" + flat + " / " + spatial);
        // 手写稿只有内容，不该比「内容 + 整段运行时」的二维整页更松。
        assertTrue(RepairBudget.SOURCE_TOKENS <= flat, "手写档不该超过二维整页：" + RepairBudget.SOURCE_TOKENS);
        assertTrue(spatial - flat > 3_000, "三维多的正是那段投影实现：" + (spatial - flat));
    }
}
