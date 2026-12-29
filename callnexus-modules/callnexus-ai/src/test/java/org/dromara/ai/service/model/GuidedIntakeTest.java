package org.dromara.ai.service.model;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@Tag("dev")
class GuidedIntakeTest {
    private static GuidedIntake repairIntake() {
        return new GuidedIntake(new AiTicketTemplateContext(null, "", "报修", List.of(
            new AiTicketTemplateContext.Field("address", "联系地址", "INPUT", true, null, List.of()),
            new AiTicketTemplateContext.Field("body", "问题描述", "TEXTAREA", true, null, List.of()))));
    }

    @Test
    void filledAddressStillAllowsDetailQuestionsWithoutReplacingModelWording() {
        var repair = repairIntake();
        repair.collect(Map.of("address", "幸福小区"), false, null, null, "幸福小区。");
        String building = "请问您住几号楼？";
        assertEquals(building, repair.guardQuestion(building, "address", 2));
        String unit = "请问是几单元？";
        assertEquals(unit, repair.guardQuestion(unit, "address", 2));
        String room = "请问门牌号是多少？";
        assertEquals(room, repair.guardQuestion(room, "address", 2));
        assertFalse(repair.confirms("是的"));
        repair.collect(Map.of("address", "幸福小区1号楼2单元101室"), false, null, null, "一号楼二单元101。");
        assertEquals("幸福小区1号楼2单元101室", repair.values().get("address"));
    }

    @Test
    void repeatedQuestionFallsBackOnlyAfterTheConfiguredLimit() {
        var repair = repairIntake();
        repair.collect(Map.of("address", "幸福小区"), false, null, null, "幸福小区。");
        String question = "请问具体地址在哪里？";
        assertEquals(question, repair.guardQuestion(question, "address", 2));
        assertEquals(question, repair.guardQuestion(question, "address", 2));
        assertNull(repair.guardQuestion(question, "address", 2));
    }

    @Test
    void unsupportedAddressCannotTriggerConfirmation() {
        var repair = repairIntake();
        repair.collect(Map.of("address", "西宁供水公司缴费", "body", "设备异常"), true, null, null, "我直接交给供水公司的呀。");
        assertFalse(repair.values().containsKey("address"));
        assertNull(repair.confirmationSpeech());
        assertFalse(repair.confirms("是的"));
        repair.rememberSpeech("地址在幸福小区。");
        repair.collect(Map.of("address", "幸福小区"), false, null, null, "请帮忙登记。");
        assertEquals("幸福小区", repair.values().get("address"));
        assertNull(repair.confirmationSpeech());
    }

    @Test
    void addressCorrectionAndConfirmationUseOneFullStop() {
        var repair = repairIntake();
        repair.collect(Map.of("address", "阳光花园1号楼101室厨房", "body", "水管漏水。"), false);
        repair.collect(Map.of("address", "锦绣苑"), true);
        assertEquals("请核对一下：联系地址：锦绣苑；问题描述：水管漏水。这些信息正确吗？", repair.confirmationSpeech());
    }

    @Test
    void prematureClosingRequiresActualConfirmationBeforeAskingForMore() {
        intake.collect(Map.of("category", "repair", "topic", "leak"), false);
        assertNull(intake.confirmationSpeech());
        assertFalse(intake.confirms("是的"));
        intake.collect(Map.of("address", "阳光花园"), false);
        assertNull(intake.confirmationSpeech());
        assertFalse(intake.confirms("是的"));
        intake.collect(Map.of(), true);
        assertNotNull(intake.confirmationSpeech());
        assertFalse(intake.confirmedForEnd());
        assertTrue(intake.confirms("是的"));
        assertTrue(intake.confirmForEnd());
        assertNull(intake.confirmationSpeech());
    }

    @Test
    void confirmationIsEditableUntilTheCallEnds() {
        intake.collect(Map.of("category", "repair", "topic", "leak", "address", "阳光花园"), true);
        assertTrue(intake.confirmForEnd());
        assertFalse(intake.saved());
        assertFalse(intake.confirms("好的"));
        intake.interruptConfirmation();
        assertTrue(intake.confirmedForEnd());
        intake.collect(Map.of("address", "锦绣苑"), true);
        assertFalse(intake.confirmedForEnd());
        assertTrue(intake.needsReconfirmation());
        assertTrue(intake.confirms("确认"));
        assertTrue(intake.confirmForEnd());
        assertEquals("锦绣苑", intake.values().get("address"));
        assertFalse(intake.needsReconfirmation());
        intake.cancel();
        assertFalse(intake.confirmedForEnd());
        assertFalse(intake.hasDraftContent());
    }

    @Test
    void finalHandlingKindReplacesEarlierSuggestionAndUncertainStaysEmpty() {
        var intake = new GuidedIntake(new AiTicketTemplateContext(null, null, "模板", java.util.List.of()));
        intake.summarizeTicketKind("simple");
        assertEquals("simple", intake.ticketKind());
        intake.summarizeTicketKind("formal");
        assertEquals("formal", intake.ticketKind());
        intake.summarizeTicketKind("feedback");
        assertNull(intake.ticketKind());
        intake.summarizeTicketKind("formal");
        intake.cancel();
        assertNull(intake.ticketKind());
    }

    @Test
    void basicConsultationSummaryCanBeRetainedWithoutCollectingPersonalFields() {
        var intake = new GuidedIntake(new AiTicketTemplateContext(null, null, "咨询", java.util.List.of()));
        intake.collect(java.util.Map.of(), true, "咨询营业时间", "咨询窗口营业时间，已提供经核验的办理指引。");
        intake.summarizeTicketKind("simple");
        assertTrue(intake.hasDraftContent());
        assertTrue(intake.values().isEmpty());
        assertTrue(intake.confirms("正确"));
    }
    @Test
    void semanticConfirmationUsesWholeUtteranceAndRejectsCorrectionsAndQuestions() {
        assertTrue(GuidedIntake.semanticConfirmationEvidence("听着没问题，就按刚才说的登记吧。", "听着没问题，就按刚才说的登记吧。"));
        assertTrue(GuidedIntake.semanticConfirmationEvidence("就照这个给我登记吧。", "就照这个给我登记吧。"));
        assertFalse(GuidedIntake.semanticConfirmationEvidence("对，没问题，但是地址不对。", "没问题"));
        assertFalse(GuidedIntake.semanticConfirmationEvidence("就按刚才说的，但电话换一个。", "就按刚才说的，但电话换一个。"));
        assertFalse(GuidedIntake.semanticConfirmationEvidence("可以登记了吗？", "可以登记了吗？"));
        assertFalse(GuidedIntake.semanticConfirmationEvidence("嗯，知道了。", "嗯，知道了。"));
    }
    private final GuidedIntake intake = new GuidedIntake(new AiTicketTemplateContext(null, "", "登记", List.of(
        new AiTicketTemplateContext.Field("category", "工单类型", "SELECT", true, null, List.of("repair", "complaint")),
        new AiTicketTemplateContext.Field("topic", "子主题", "SELECT", true, null, List.of("leak"),
            Map.of(), "category", Map.of("leak", List.of("repair"))),
        new AiTicketTemplateContext.Field("address", "位置", "INPUT", true, null, List.of()))));

    @Test
    void changingCategoryClearsOnlyIncompatibleTopic() {
        intake.collect(Map.of("category", "repair", "topic", "leak", "address", "阳光花园"), true);
        assertTrue(intake.confirms("确认。"));
        assertTrue(intake.confirmationSpeech().contains("阳光花园"));
        intake.collect(Map.of("category", "complaint"), true);
        assertEquals(Map.of("category", "complaint", "address", "阳光花园"), intake.values());
        assertEquals(List.of("topic"), intake.missing());
        assertFalse(intake.confirms("确认"));
    }

    @Test
    void unrelatedTurnInvalidatesConfirmationWithoutLosingFacts() {
        intake.collect(Map.of("category", "repair", "topic", "leak", "address", "阳光花园"), true);
        intake.interruptConfirmation();
        assertFalse(intake.confirms("是的"));
        assertEquals("阳光花园", intake.values().get("address"));
    }

    @Test
    void cancellationDiscardsUnsavedFieldsAndUnknownValuesAreIgnored() {
        intake.collect(Map.of("category", "未知", "address", "阳光花园", "unknown", "ignored"), true);
        assertEquals(Map.of("address", "阳光花园"), intake.values());
        assertFalse(intake.confirms("确认"));
        intake.cancel();
        assertFalse(intake.active());
        assertTrue(intake.values().isEmpty());
    }

    @Test
    void repeatedAffirmationConfirmsButCorrectionsAndQuestionsDoNot() {
        intake.collect(Map.of("category", "repair", "topic", "leak", "address", "阳光花园"), true);
        assertTrue(intake.confirms("正确"));
        assertTrue(intake.confirms("是，是的，是的，是的。"));
        assertTrue(intake.confirms("嗯，正确，正确。"));
        assertTrue(intake.confirms("对，正确，正确，正确的。"));
        assertTrue(intake.confirms("好的，好的。"));
        assertTrue(intake.confirms("对的。"));
        assertFalse(intake.confirms("好的，但联系电话不对"));
        assertFalse(intake.confirms("不正确"));
        assertFalse(intake.confirms("对，楼号改成12号"));
        assertFalse(intake.confirms("是的，但电话不对"));
        assertFalse(intake.confirms("确认了吗"));
        assertFalse(intake.confirms("嗯"));
    }

    @Test
    void confirmationCanBeConfiguredButIsOnlyAcceptedInPendingState() {
        intake.setAdditionalConfirmations("可以按这个登记\n内容属实");
        assertFalse(intake.confirms("可以按这个登记"));
        intake.collect(Map.of("category", "repair", "topic", "leak", "address", "阳光花园"), true);
        assertTrue(intake.confirms("好的，是的，没问题。"));
        assertTrue(intake.confirms("可以按这个登记。"));
        assertFalse(intake.confirms("可以按这个登记，但是电话不对"));
        assertThrows(IllegalArgumentException.class, () -> GuidedIntake.parseConfirmations("不用登记"));
        assertThrows(IllegalArgumentException.class, () -> GuidedIntake.parseConfirmations("可以了吗？"));
    }

    @Test
    void draftTitleAndSummaryDescribeTheConversationAndDoNotReplaceFormData() {
        String detail = "用户反映阳光花园从早上开始无水，当前只确认自家受影响，希望安排排查。";
        intake.collect(Map.of("address", "阳光花园"), false, "阳光花园单户无水", detail);
        assertEquals("阳光花园单户无水", intake.draftTitle());
        assertEquals(detail, intake.draftSummary());
        assertEquals("阳光花园", intake.values().get("address"));
        intake.collect(Map.of("address", "另一个小区"), false, null, null);
        assertEquals("来电事项待核实", intake.draftTitle());
        assertEquals("", intake.draftSummary());
    }

    @Test
    void retainedDraftIsNotOverwrittenByLaterTurns() {
        intake.collect(Map.of("address", "阳光花园"), false);
        intake.markSaved();
        intake.collect(Map.of("address", "另一小区"), false);
        intake.cancel();
        assertEquals("阳光花园", intake.values().get("address"));
        assertFalse(intake.confirms("确认"));
    }
}
