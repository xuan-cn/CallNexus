package org.dromara.ai.service.model;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.dromara.ai.service.model.GuidedIntake.CallbackCapture.*;
import static org.junit.jupiter.api.Assertions.*;

@Tag("dev")
class GuidedCallbackIntakeTest {
    private static final String ASK = "方便用当前来电号码回拨吗？也可以报一个其他号码。";
    private static final String CALLER = "13800138000";
    private static final String ALTERNATE = "13900139000";

    @Test
    void shortenedCurrentCallerAnswerRequiresAnExplicitCallbackChoice() {
        var intake = active();
        assertEquals(NONE, intake.captureCallback("嗯，当前来电。", CALLER, "请说一下地址。"));
        assertEquals(NONE, intake.captureCallback("嗯，当前来电？", CALLER, ASK));
        assertEquals(NONE, intake.captureCallback("嗯，当前来电，但是我要投诉。", CALLER, ASK));
        assertEquals(CALLER_UNAVAILABLE, intake.captureCallback("嗯，当前来电。", "anonymous", ASK));
        assertEquals(CAPTURED, intake.captureCallback("嗯，当前来电。", CALLER, ASK));
        assertEquals(CALLER, intake.values().get("callback"));
    }

    @Test
    void fillerRepromptsOnceWithoutFillingOrConfirmingThePhone() {
        var intake = active();
        assertNull(intake.shortFillerReprompt("嗯，我说的不是这个号。", ASK));
        assertNull(intake.shortFillerReprompt("嗯？", ASK));
        assertNull(intake.shortFillerReprompt("啊。", "您还要查停水吗？"));
        assertTrue(intake.shortFillerReprompt("唔，啊。", ASK).contains("方便联系的号码"));
        assertTrue(intake.missing().contains("callback"));
        assertNull(intake.shortFillerReprompt("嗯。", ASK));
    }

    @Test
    void explicitConsentStoresActualCurrentNumberAndEnablesConfirmation() {
        var intake = active();
        assertEquals(CAPTURED, intake.captureCallback("嗯，就这个拨打的电话。", CALLER, ASK));
        assertEquals(CALLER, intake.values().get("callback"));
        assertTrue(intake.missing().isEmpty());
        String reply = intake.callbackFollowUp();
        assertTrue(reply.contains("尾号：8000"));
        assertFalse(reply.contains(CALLER));
        assertTrue(intake.confirms("正确"));
    }

    @Test
    void affirmativeReplyOnlyUsesCallerAfterExplicitCallbackQuestion() {
        var intake = active();
        assertEquals(NONE, intake.captureCallback("可以", CALLER, "请问影响通行吗？"));
        assertEquals(CAPTURED, intake.captureCallback("可以", CALLER, ASK));
        assertEquals(CALLER, intake.values().get("callback"));
    }

    @Test
    void repeatedExplicitConsentIsAcceptedButMixedConcernIsNot() {
        var intake = active();
        assertEquals(NONE, intake.captureCallback("嗯就这个电话，感觉这个是能成，但是嗯通不了。", CALLER, ASK));
        assertEquals(CAPTURED, intake.captureCallback("嗯，这个电话就行，打这个电话。", CALLER, ASK));
        assertEquals(CALLER, intake.values().get("callback"));
    }

    @Test
    void alternateNumberRequiresContextAndInvalidNumberNeverReplacesIt() {
        var intake = active();
        assertEquals(NONE, intake.captureCallback(ALTERNATE, CALLER, "请说一下您的户号。"));
        assertEquals(CAPTURED, intake.captureCallback(ALTERNATE, CALLER, "请问联系电话是多少？"));
        assertEquals(INVALID, intake.captureCallback("123456", CALLER, ASK));
        assertEquals(ALTERNATE, intake.values().get("callback"));
    }

    @Test
    void missingCallerAndNegativeAnswerAreNotSilentlyAccepted() {
        var intake = active();
        assertEquals(NONE, intake.captureCallback("不用这个电话", CALLER, ASK));
        assertEquals(NONE, intake.captureCallback("就这个电话吗？", CALLER, ASK));
        assertEquals(CALLER_UNAVAILABLE, intake.captureCallback("就这个电话", "anonymous", ASK));
        assertFalse(intake.hasCallback());
    }

    @Test
    void laterModelTurnCannotInventOrClearStoredPhone() {
        var intake = active();
        intake.captureCallback("就这个电话", CALLER, ASK);
        intake.collect(Map.of("callback", ALTERNATE), false, null, null, "没有了。");
        var updates = new java.util.HashMap<String, Object>();
        updates.put("callback", null);
        intake.collect(updates, false, null, null, "没有了。");
        assertEquals(CALLER, intake.values().get("callback"));
        assertFalse(intake.asksCallback("好的，回电号码已记录。还需要补充地址，方便说一下吗？"));
    }

    private static GuidedIntake active() {
        var intake = intake(null);
        intake.collect(Map.of("detail", "公共区域漏水"), false);
        return intake;
    }

    @Test
    void inboundNumberIsDefaultedOnlyDuringIntakeAndDoesNotCreateContent() {
        var intake = intake(CALLER);
        assertFalse(intake.active());
        assertFalse(intake.hasCallback());
        intake.collect(Map.of(), true);
        assertEquals(CALLER, intake.values().get("callback"));
        assertFalse(intake.hasDraftContent());
        assertEquals(List.of("detail"), intake.missing());
        intake.collect(Map.of("detail", "漏水"), true);
        assertTrue(intake.confirmationSpeech().contains("尾号"));
        assertFalse(intake("anonymous").canDefaultCallback());
    }

    @Test
    void explicitReplacementWinsAndTheRejectedDefaultDoesNotComeBack() {
        var intake = intake(CALLER);
        intake.collect(Map.of("detail", "漏水", "callback", ALTERNATE), true, null, null, "我家漏水，户号是" + ALTERNATE);
        assertEquals(CALLER, intake.values().get("callback"));
        intake.noteCallbackPreference("不要打这个号，回拨号码换一个。");
        intake.collect(Map.of(), true, null, null, "漏水。");
        assertEquals(List.of("callback"), intake.missing());
        assertFalse(intake.hasCallback());
        assertEquals(CAPTURED, intake.captureCallback(ALTERNATE, CALLER, ASK));
        intake.collect(Map.of(), true);
        assertEquals(ALTERNATE, intake.values().get("callback"));
    }

    @Test
    void acceptsShortNaturalWordingForThisNumber() {
        var intake = active();
        assertEquals(CAPTURED, intake.captureCallback("打这个号就行。", CALLER, ASK));
        assertEquals(CAPTURED, intake.captureCallback("打这个电话就可以了。", CALLER, ASK));
    }

    @Test
    void missingNumberDoesNotRepromptIndefinitely() {
        var intake = active();
        String ask = "请您报一个方便回拨的号码。";
        assertFalse(intake.callbackQuestionLimitReached(ask));
        assertFalse(intake.callbackQuestionLimitReached(ask));
        assertTrue(intake.callbackQuestionLimitReached(ask));
        assertEquals(CAPTURED, intake.captureCallback(ALTERNATE, CALLER, ASK));
        assertFalse(intake.callbackQuestionLimitReached(ask));
    }

    private static GuidedIntake intake(String callerNumber) {
        var template = new AiTicketTemplateContext(null, null, "报修", List.of(
            new AiTicketTemplateContext.Field("detail", "情况", "TEXTAREA", true, null, List.of()),
            new AiTicketTemplateContext.Field("callback", "联系电话", "INPUT", true, null, List.of())));
        return new GuidedIntake(template, java.util.Set.of(), callerNumber);
    }
}
