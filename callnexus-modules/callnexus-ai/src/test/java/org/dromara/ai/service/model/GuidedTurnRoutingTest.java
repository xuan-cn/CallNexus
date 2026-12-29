package org.dromara.ai.service.model;

import org.junit.jupiter.api.Test;

import static org.dromara.ai.service.model.GuidedTurnRouting.Path.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@org.junit.jupiter.api.Tag("dev")
class GuidedTurnRoutingTest {
    @Test
    void suppressLookupDescriptionsOnlyForNumericIntakeAnswers() {
        assertTrue(GuidedTurnRouting.numericIntakeReply("一号楼一单元。", "请问几号楼几单元？"));
        assertTrue(GuidedTurnRouting.numericIntakeReply("101。", "请问房号是多少？"));
        assertTrue(GuidedTurnRouting.numericIntakeReply("13800000000", "请提供回拨电话。"));
        assertFalse(GuidedTurnRouting.numericIntakeReply("供水公司", "请问交给物业还是供水公司？"));
        assertFalse(GuidedTurnRouting.numericIntakeReply("101，帮我查余额", "请问房号是多少？"));
        assertFalse(GuidedTurnRouting.numericIntakeReply("12345678", "请问户号或电话号码？"));
    }

    @Test
    void skipsOnlyRepliesCompatibleWithThePriorQuestion() {
        String address = "请问您的具体地址是哪里？";
        assertTrue(GuidedTurnRouting.answersIntakeQuestion("三号楼二单元101。", address));
        assertTrue(GuidedTurnRouting.answersIntakeQuestion("供水公司。", "请问是交给物业还是供水公司？"));
        assertTrue(GuidedTurnRouting.answersIntakeQuestion("用本机号码", "请提供回拨号码。"));
        assertFalse(GuidedTurnRouting.answersIntakeQuestion("三号楼二单元101。", "请问什么时候发生的？"));
        assertFalse(GuidedTurnRouting.answersIntakeQuestion("阳光花园，过户要带什么材料？", address));
        assertFalse(GuidedTurnRouting.answersIntakeQuestion("锦绣苑有人受伤", address));
        assertFalse(GuidedTurnRouting.answersIntakeQuestion("我要查余额", address));
    }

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
        assertEquals(KNOWLEDGE_RETRIEVAL, GuidedTurnRouting.select("张三丰便民超市附近", false));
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
    }
}
