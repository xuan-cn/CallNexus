package org.dromara.ai.service;

import org.dromara.ai.service.model.AiTicketTemplateContext;
import org.dromara.ai.service.model.GuidedIntake;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.dromara.ai.service.AiRealtimeMrcpEventService.GuidedDraftTrigger.*;
import static org.dromara.ai.service.AiRealtimeMrcpEventService.guidedEndTrigger;
import static org.junit.jupiter.api.Assertions.*;

@Tag("dev")
class GuidedDeferredRetentionTest {
    @Test
    void ticketAskModeAppendsConfiguredQuestionAfterConfirmation() {
        var policy = new org.dromara.ai.service.model.GuidedCallPolicy(true, 2, false, true,
            org.dromara.ai.service.model.GuidedCallPolicy.Mode.OFF,
            org.dromara.ai.service.model.GuidedCallPolicy.Mode.OFF,
            org.dromara.ai.service.model.GuidedCallPolicy.Mode.ASK,
            5, 0, true, "请问您还有其他问题吗？", "再见。", null, "");
        var closing = new GuidedClosing();
        var text = closing.stage(policy, policy.ticket(), 8, 1L, "已记下。", false, 0, null);
        assertEquals("已记下。请问您还有其他问题吗？", text);
        assertTrue(closing.current().ask());
        assertTrue(GuidedClosing.explicitEnd("没有了。", true));
        assertTrue(GuidedClosing.claimsRegistration("已经为您登记好了。"));
        assertFalse(GuidedClosing.claimsRegistration("请确认是否登记？"));
    }

    @Test
    void onlyUnchangedConfirmationGetsConfirmedTriggerOnNormalEnd() {
        var intake = new GuidedIntake(new AiTicketTemplateContext(null, null, "报修", List.of()));
        String mode = "AUTO_FORMAL_SIMPLE";
        intake.collect(Map.of(), true, "漏水报修", "厨房漏水");
        assertEquals(HANGUP, guidedEndTrigger("CHANNEL_HANGUP", false, mode, intake));
        assertTrue(intake.confirmForEnd());
        assertEquals(CONFIRMED, guidedEndTrigger("CHANNEL_HANGUP", false, mode, intake));
        assertEquals(CONFIRMED, guidedEndTrigger("GUIDED_END", false, mode, intake));
        assertEquals(REVIEW, guidedEndTrigger("CHANNEL_HANGUP", true, mode, intake));
        assertEquals(REVIEW, guidedEndTrigger("AI_ERROR", false, mode, intake));
        intake.collect(Map.of(), true, "漏水报修", "更正为卫生间漏水");
        assertEquals(REVIEW, guidedEndTrigger("CHANNEL_HANGUP", false, mode, intake));
        assertTrue(intake.confirmForEnd());
        assertEquals(CONFIRMED, guidedEndTrigger("CHANNEL_HANGUP_COMPLETE", false, mode, intake));
    }
}
