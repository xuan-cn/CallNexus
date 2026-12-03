package org.dromara.ai.service.model;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@Tag("dev")
class GuidedLandmarkIntakeTest {
    @Test
    void locationFillerPromptsForAClueButDoesNotTreatDialectOrCorrectionsAsFillers() {
        var intake = intake(true);
        var question = "请问具体在哪个位置？";
        assertNull(intake.shortFillerReprompt("尕巷子那个口。", question));
        assertNull(intake.shortFillerReprompt("嗯，不是东区。", question));
        assertNull(intake.shortFillerReprompt("嗯，先转人工。", question));
        assertTrue(intake.shortFillerReprompt("啊。", question).contains("地标"));
        assertFalse(intake.values().containsKey("address"));
        assertNull(intake.shortFillerReprompt("嗯。", question));
    }

    @Test
    void fastReplyAcceptsOnlyStandaloneNamedLandmarkInLocationCollection() {
        var intake = intake(true);
        var question = "请问具体在哪个位置？";
        assertFalse(intake.captureLandmarkForFastReply("张三丰便民超市附近，我要投诉", question));
        assertFalse(intake.captureLandmarkForFastReply("张三丰便民超市附近有人受伤", question));
        assertFalse(intake.captureLandmarkForFastReply("张三丰便民超市附近", "您的联系电话是多少？"));
        assertTrue(intake.captureLandmarkForFastReply("张三丰便民超市附近", question));
        assertFalse(intake.captureLandmarkForFastReply("中心广场对面", question));
        assertEquals("张三丰便民超市附近", intake.values().get("address"));
        assertTrue(intake.locationFollowUp().contains("位置线索"));
    }

    @Test
    void namedLandmarkSatisfiesVoiceIntakeWithoutInventingRequiredCommunity() {
        var intake = intake(true);
        intake.captureLandmark("有便民超市，叫张三丰便民超市。", "请问这个便民超市叫什么名字？");
        assertEquals("张三丰便民超市附近", intake.values().get("address"));
        intake.captureLandmark("就这个超市附近。", "请问具体是哪个小区？");
        assertEquals("张三丰便民超市附近", intake.values().get("address"));
        assertFalse(intake.values().containsKey("community"));
        assertEquals(List.of("community"), intake.reviewMissing());
        assertTrue(intake.missing().isEmpty());
        assertTrue(intake.locationFollowUp().contains("位置线索：张三丰便民超市附近"));
        assertTrue(intake.confirms("正确"));
        assertTrue(intake.draftSummary().contains("待核实"));
    }

    @Test
    void unnamedLandmarkAndQuestionsDoNotSatisfyAddress() {
        var intake = intake(true);
        intake.captureLandmark("附近有一个便民超市。", "请问附近有什么地标？");
        intake.captureLandmark("是在人民医院吗？", "请问具体是哪个小区？");
        assertFalse(intake.hasLandmarkClue());
        assertEquals(List.of("address", "community"), intake.missing());
    }

    @Test
    void noAddressFieldStillRetainsNamedClueInSummaryAndDoesNotGuessCommunity() {
        var intake = intake(false);
        intake.captureLandmark("中心广场对面。", "请问您所在的位置？");
        intake.collect(Map.of("community", "中心小区"), true, null, null, "不知道小区名");
        assertEquals(List.of("community"), intake.reviewMissing());
        assertFalse(intake.values().containsKey("community"));
        assertTrue(intake.draftSummary().contains("中心广场对面"));
        assertTrue(intake.confirmationSpeech().contains("位置线索：中心广场对面"));
    }

    private static GuidedIntake intake(boolean address) {
        var fields = new java.util.ArrayList<AiTicketTemplateContext.Field>();
        fields.add(new AiTicketTemplateContext.Field("issue", "问题描述", "TEXTAREA", true, null, List.of()));
        if (address) fields.add(new AiTicketTemplateContext.Field("address", "联系地址", "INPUT", true, null, List.of()));
        fields.add(new AiTicketTemplateContext.Field("community", "小区名称", "INPUT", true, null, List.of()));
        var state = new GuidedIntake(new AiTicketTemplateContext(null, null, "报修", fields));
        state.collect(Map.of("issue", "用户反映有故障，具体故障待核实"), false);
        return state;
    }
}
