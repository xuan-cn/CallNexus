package org.dromara.ai.service.model;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("dev")
class GuidedBusinessPromptSliceTest {
    private static final String PROMPT = """
        总则。
        【一、优先处理】
        先判断。
        【二、查询与子流程】
        查余额。
        【三、缴费对象与管理范围】
        先问缴费对象。
        【四、停水、水质、反馈】
        停水公告。
        【五、报修与投诉】
        漏水按报修采集。
        【六、地址与联系方式】
        记录地址。
        【七、结束】
        没有了就结束。
        """;

    @Test
    void keepsFullPromptWhenTheTurnHasNoClearStep() {
        assertEquals(PROMPT, GuidedBusinessPromptSlice.forTurn(PROMPT, "你好", null, false));
    }

    @Test
    void keepsRepairSectionsAndDropsUnrelatedQueryRules() {
        String sliced = GuidedBusinessPromptSlice.forTurn(PROMPT, "家里漏水了", "请问有什么可以帮您", false);
        assertTrue(sliced.contains("漏水按报修采集"));
        assertFalse(sliced.contains("查余额"));
        assertFalse(sliced.contains("先问缴费对象"));
        assertFalse(sliced.contains("记录地址"));
        assertTrue(sliced.contains("先判断"));
        assertTrue(sliced.contains("没有了就结束"));
    }

    @Test
    void keepsQuerySectionForBalanceQuestions() {
        String sliced = GuidedBusinessPromptSlice.forTurn(PROMPT, "帮我查一下余额", null, false);
        assertTrue(sliced.contains("查余额"));
        assertFalse(sliced.contains("报修采集"));
    }

    @Test
    void fallsBackWhenTheOperatorPromptHasNoSections() {
        assertEquals("只问一项。", GuidedBusinessPromptSlice.forTurn("只问一项。", "漏水", null, true));
    }
}
