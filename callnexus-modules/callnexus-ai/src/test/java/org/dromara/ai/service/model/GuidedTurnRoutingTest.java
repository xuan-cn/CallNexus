package org.dromara.ai.service.model;

import org.junit.jupiter.api.Test;

import static org.dromara.ai.service.model.GuidedTurnRouting.Path.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

class GuidedTurnRoutingTest {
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
