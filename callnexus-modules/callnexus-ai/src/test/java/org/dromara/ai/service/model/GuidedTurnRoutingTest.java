package org.dromara.ai.service.model;

import org.junit.jupiter.api.Test;

import static org.dromara.ai.service.model.GuidedTurnRouting.Path.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@org.junit.jupiter.api.Tag("dev")
class GuidedTurnRoutingTest {
    @Test
    void learnsPublicQuestionsButNotFieldsOrWorkflowActions() {
        var answer = new GuidedTurnDecision(GuidedTurnDecision.Action.CHAT, "可以在线申请。", null, null, null, null, null);
        assertTrue(GuidedTurnRouting.isFaqAnswer("如何申请？", answer));
        for (var text : java.util.List.of("谢谢", "12345678", "东街小区", "你好", "可以查12345678吗？")) {
            assertFalse(GuidedTurnRouting.isFaqAnswer(text, answer));
        }
        for (var action : java.util.List.of(GuidedTurnDecision.Action.COLLECT, GuidedTurnDecision.Action.TRANSFER,
            GuidedTurnDecision.Action.START_CAPABILITY)) {
            assertFalse(GuidedTurnRouting.isFaqAnswer("怎么办？",
                new GuidedTurnDecision(action, "正在办理。", null, null, null, null, null)));
        }
    }

    @Test
    void keepsLocationAnswersInTheCurrentMatterWithoutBlockingExplicitNewRequests() {
        String question = "好的，请问具体在哪个小区？";
        assertTrue(GuidedTurnRouting.answersLocationQuestion("嗯，阳光花园。", question));
        assertTrue(GuidedTurnRouting.answersLocationQuestion("阳光花园小区一号楼一单元1001。", question));
        assertFalse(GuidedTurnRouting.answersLocationQuestion("阳光花园今天有停水公告吗", question));
        assertFalse(GuidedTurnRouting.answersLocationQuestion("阳光花园，顺便帮我查有没有停水公告", question));
        assertFalse(GuidedTurnRouting.answersLocationQuestion("阳光花园，我要投诉", question));
        assertFalse(GuidedTurnRouting.answersLocationQuestion("阳光花园", "您好，需要什么帮助？"));
    }

    @Test
    void treatsBareDistrictNamesAsAnswersOnlyAfterLocationQuestions() {
        String question = "好的，请问小区属于哪个区？";
        assertTrue(GuidedTurnRouting.answersLocationQuestion("嗯，城东区。", question));
        assertTrue(GuidedTurnRouting.answersLocationQuestion("呃，在城西区。", question));
        assertTrue(GuidedTurnRouting.answersLocationQuestion("东区", question));
        assertFalse(GuidedTurnRouting.answersLocationQuestion("城东区", "您好，需要什么帮助？"));
        assertFalse(GuidedTurnRouting.answersLocationQuestion("帮我查城东区", question));
        assertFalse(GuidedTurnRouting.answersLocationQuestion("城东区今天有没有停水公告", question));
    }
    @Test
    void onlyBypassesCapabilityRoutingForStandaloneAcknowledgmentsAndProcedures() {
        assertTrue(GuidedTurnRouting.skipCapabilityForStandaloneSpeech("好，好。"));
        assertTrue(GuidedTurnRouting.skipCapabilityForStandaloneSpeech("请问过户要带什么材料？"));
        assertFalse(GuidedTurnRouting.skipCapabilityForStandaloneSpeech("好的，我要投诉"));
        assertFalse(GuidedTurnRouting.skipCapabilityForStandaloneSpeech("过户带什么材料？帮我转人工"));
        assertFalse(GuidedTurnRouting.skipCapabilityForStandaloneSpeech("帮我查一下我家的水费"));
        assertEquals(MODEL_NO_KNOWLEDGE, GuidedTurnRouting.select("好的。", false));
    }
    @Test
    void skipsKnowledgeForPlainCollectionAndCorrectionsOnlyDuringIntake() {
        assertEquals(MODEL_NO_KNOWLEDGE, GuidedTurnRouting.select("张三丰便民超市附近", true));
        assertEquals(MODEL_NO_KNOWLEDGE, GuidedTurnRouting.select("169栋2单元", true));
        assertEquals(MODEL_NO_KNOWLEDGE, GuidedTurnRouting.select("不是一号楼，是二号楼", true));
        assertEquals(MODEL_NO_KNOWLEDGE, GuidedTurnRouting.select("好的，好的。", true));
        assertEquals(MODEL_NO_KNOWLEDGE, GuidedTurnRouting.select("在室内。", true));
        assertEquals(MODEL_NO_KNOWLEDGE, GuidedTurnRouting.select("前面。", true));
        assertEquals(MODEL_NO_KNOWLEDGE, GuidedTurnRouting.select("交给供水公司的。", true));
        assertEquals(KNOWLEDGE_RETRIEVAL, GuidedTurnRouting.select("张三丰便民超市附近", false));
        assertEquals(KNOWLEDGE_RETRIEVAL, GuidedTurnRouting.select("在室内。", false));
    }

    @Test
    void keepsAmbiguousAndMixedRequestsOutOfDirectFaqAndFieldCapture() {
        assertEquals(PROCEDURE, GuidedTurnRouting.select("请问过户要带什么材料？", false));
        assertEquals(KNOWLEDGE_RETRIEVAL, GuidedTurnRouting.select("过户带什么材料？我还要投诉。", true));
        assertEquals(KNOWLEDGE_RETRIEVAL, GuidedTurnRouting.select("位置是中心公园，之前的处理我想投诉", true));
        assertEquals(KNOWLEDGE_RETRIEVAL, GuidedTurnRouting.select("市民广场附近有人受伤", true));
        assertEquals(KNOWLEDGE_RETRIEVAL, GuidedTurnRouting.select("是阳光花园吗？", true));
        assertEquals(LIVE_QUERY, GuidedTurnRouting.select("查一下我家水费，还要转人工", true));
        assertEquals(LIVE_QUERY, GuidedTurnRouting.select("几点来水", false));
        assertTrue(GuidedTurnRouting.isLiveQuery("帮我查一下水费"));
        assertFalse(GuidedTurnRouting.isLiveQuery("水费怎么交"));
    }

    @Test
    void allowsStrictFallbackOnlyForClearKnowledgeQuestions() {
        assertTrue(GuidedTurnRouting.allowsStrictKnowledgeFallback("什么是自来水"));
        assertTrue(GuidedTurnRouting.allowsStrictKnowledgeFallback("请问过户要带什么材料？"));
        assertTrue(GuidedTurnRouting.allowsStrictKnowledgeFallback("水费怎么交"));
        assertFalse(GuidedTurnRouting.allowsStrictKnowledgeFallback("家里漏水了"));
        assertFalse(GuidedTurnRouting.allowsStrictKnowledgeFallback("漏水了怎么办"));
        assertFalse(GuidedTurnRouting.allowsStrictKnowledgeFallback("帮我查一下水费"));
        assertFalse(GuidedTurnRouting.allowsStrictKnowledgeFallback("我要投诉"));
        assertFalse(GuidedTurnRouting.allowsStrictKnowledgeFallback("转人工"));
    }
}
