package org.dromara.ai.service;

import org.dromara.ai.service.model.AiTicketTemplateContext;
import org.dromara.ai.service.model.GuidedCallPolicy;
import org.dromara.ai.service.model.GuidedIntake;
import org.dromara.ai.service.model.GuidedTurnDecision;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.dromara.ai.service.model.GuidedCallPolicy.Mode.*;
import static org.junit.jupiter.api.Assertions.*;

@Tag("dev")
class GuidedClosingTest {
    private final GuidedCallPolicy policy = new GuidedCallPolicy(true, 2, false, true, ASK, ASK, DIRECT,
        5, 1, true, "还有其他需求吗？", "再见！", null, "");

    @Test void longGuidanceIsAcceptedAndIncludedInFull() {
        String guidance = "判断是否需要继续办理。".repeat(2500);
        var configured = new GuidedCallPolicy(true, 2, false, true, ASK, ASK, DIRECT,
            5, 1, true, policy.question(), policy.farewell(), null, guidance);
        assertDoesNotThrow(configured::validate);
        assertTrue(configured.instructions().endsWith(guidance));
    }

    @Test void noAccidentalEndOnConfirmationOrNewRequest() {
        for (String text : List.of("对", "好的", "是的", "谢谢", "没有了，但是我要报修", "再见，另外帮我查询", "先别挂了")) {
            assertFalse(GuidedClosing.explicitEnd(text, true));
            assertFalse(GuidedClosing.endEvidence(text, text));
        }
        assertTrue(GuidedClosing.explicitEnd("没有了，谢谢。", true));
        assertTrue(GuidedClosing.explicitEnd("没有。", true));
        assertFalse(GuidedClosing.explicitEnd("没有。", false));
        assertFalse(GuidedClosing.explicitEnd("没有了？", true));
        assertFalse(GuidedClosing.endEvidence("我还有问题", "再见"));
    }

    @Test void recognizesSpokenFollowUpsAndNoisyGoodbyesWithoutEndingBusinessAnswers() {
        for (String question : List.of("请问您还需要办理什么？", "查询完毕。请问还有其他需要帮助的吗？", "还有别的事项吗？")) {
            boolean askedMore = GuidedClosing.asksMore(question, "还有别的事项吗？");
            assertTrue(askedMore);
            for (String answer : List.of("没有了。", "没了。", "拜拜。\uFFFD\uFFFD")) {
                assertTrue(GuidedClosing.explicitEnd(answer, askedMore));
            }
        }
        assertTrue(GuidedClosing.farewell("拜拜。\uFFFD\uFFFD"));
        assertTrue(GuidedClosing.endEvidence("拜拜。\uFFFD\uFFFD", "拜拜"));
        assertFalse(GuidedClosing.asksMore("请问您家还有水吗？", policy.question()));
        assertFalse(GuidedClosing.explicitEnd("没了。", false));
        assertFalse(GuidedClosing.farewell("没有了"));
        assertFalse(GuidedClosing.endEvidence("拜拜，等下我还要查一项", "拜拜"));
        assertFalse(GuidedClosing.explicitEnd("没有了，帮我转人工。", true));
    }

    @Test void speechAfterQuestionCancelsSilenceButDoesNotInterruptPlayback() {
        var state = new GuidedClosing();
        state.stage(policy, ASK, 1, 2, "答复", false, 1, null);
        var question = state.current();
        state.onSpeechStart(true);
        assertEquals(question, state.current());
        state.onSpeechStart(false);
        assertFalse(state.claim(question));
        state.stage(policy, DIRECT, 2, 3, "已完成。", false, 0, null);
        var farewell = state.current();
        state.onSpeechStart(false);
        assertTrue(state.claim(farewell));
    }

    @Test void staleTimersAndDuplicateCompletionsCannotClaimAnotherTurn() {
        var state = new GuidedClosing();
        assertEquals("答复。还有其他需求吗？", state.stage(policy, ASK, 1, 2, "答复", false, 1, null));
        var first = state.current();
        assertTrue(first.ask());
        state.cancel();
        assertEquals("已完成。再见！", state.stage(policy, DIRECT, 2, 3, "已完成。", false, 0, null));
        var second = state.current();
        assertFalse(state.claim(first));
        assertTrue(state.claim(second));
        assertFalse(state.claim(second));
    }

    @Test void disabledAndMediaModes() {
        var state = new GuidedClosing();
        assertEquals("回复", state.stage(GuidedCallPolicy.DEFAULT, DIRECT, 1, 1, "回复", false, 0, null));
        assertNull(state.current());
        assertEquals("", state.stage(policy, SMART, 2, 2, "", true, 0, "sound.wav"));
        assertEquals("sound.wav", state.current().media());
        assertFalse(state.current().ask());
        assertEquals(policy.question(), state.stage(policy, SMART, 3, 3, "", false, 0, null));
    }

    @Test void preserveConsultationUntilHangupButNotWhenEscalated() {
        var answer = new GuidedTurnDecision(GuidedTurnDecision.Action.CHECK_MORE, "答复", Map.of(), "标题", "摘要", null, "simple");
        assertTrue(AiRealtimeMrcpEventService.isConsultationReply(answer));
        var end = new GuidedTurnDecision(GuidedTurnDecision.Action.END_CALL, "", Map.of(), null, null, "再见", null);
        assertSame(answer, AiRealtimeMrcpEventService.retainConsultationCandidate(answer, end));
        assertTrue(AiRealtimeMrcpEventService.consultationEndAllowsRetention("GUIDED_END"));
        var collect = new GuidedTurnDecision(GuidedTurnDecision.Action.COLLECT, "", Map.of(), null, null, null, "formal");
        assertNull(AiRealtimeMrcpEventService.retainConsultationCandidate(answer, collect));
    }

    @Test void skipKnownFieldsCountRephrasingAndResetAfterCancel() {
        var intake = new GuidedIntake(new AiTicketTemplateContext(null, "", "登记", List.of(
            new AiTicketTemplateContext.Field("place", "地点", "INPUT", false, null, List.of()),
            new AiTicketTemplateContext.Field("name", "姓名", "INPUT", true, null, List.of()))));
        intake.collect(Map.of("place", "地点甲"), false);
        String placeQuestion = "请问地点？";
        assertEquals(placeQuestion, intake.guardQuestion(placeQuestion, "place", 2));
        String askName = "怎么称呼？";
        assertEquals(askName, intake.guardQuestion(askName, "name", 2));
        assertEquals(askName, intake.guardQuestion(askName, "name", 2));
        assertNull(intake.guardQuestion(askName, "name", 2));
        intake.collect(Map.of("name", "甲"), false);
        String nameQuestion = "请说姓名？";
        assertEquals(nameQuestion, intake.guardQuestion(nameQuestion, "name", 2));
        assertEquals(nameQuestion, intake.guardQuestion(nameQuestion, "name", 2));
        assertNull(intake.guardQuestion(nameQuestion, "name", 2));
        assertFalse(intake.confirms("是的"));
        intake.cancel();
        assertTrue(intake.questionCounts().isEmpty());
    }
}
