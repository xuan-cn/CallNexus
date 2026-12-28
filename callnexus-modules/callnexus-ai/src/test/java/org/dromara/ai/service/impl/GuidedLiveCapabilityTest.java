package org.dromara.ai.service.impl;

import org.dromara.ai.service.model.GuidedTurnDecision;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@Tag("dev")
class GuidedLiveCapabilityTest {
    private static final GuidedTurnDecision.Capability FEE = new GuidedTurnDecision.Capability(
        "12", "水费查询", "用户要查询水费、欠费、余额", "", Map.of());
    private static final GuidedTurnDecision.Capability OUTAGE = new GuidedTurnDecision.Capability(
        "13", "停水查询", "用户要查询停水、来水时间", "", Map.of());

    @Test
    void uniqueConfiguredCapabilityIsAskedBeforeCallingTheModel() {
        var decision = AiAgentApplicationServiceImpl.uniqueLiveCapability("帮我查一下水费", List.of(FEE, OUTAGE));
        assertNotNull(decision);
        assertEquals(GuidedTurnDecision.Action.ASK_CAPABILITY_CONFIRMATION, decision.action());
        assertEquals("12", decision.capabilityId());
        assertTrue(decision.reply().contains("水费查询"));
    }

    @Test
    void overlappingOrMixedLiveQueriesStayWithTheModel() {
        var both = new GuidedTurnDecision.Capability("14", "综合查询", "查询水费或停水", "", Map.of());
        assertNull(AiAgentApplicationServiceImpl.uniqueLiveCapability("帮我查一下水费", List.of(FEE, both)));
        assertNull(AiAgentApplicationServiceImpl.uniqueLiveCapability("查一下水费，还要转人工", List.of(FEE)));
        assertNull(AiAgentApplicationServiceImpl.uniqueLiveCapability("水费怎么交", List.of(FEE)));
        assertNull(AiAgentApplicationServiceImpl.uniqueLiveCapability("帮我查一下水费", List.of()));
    }

    @Test
    void namedLiveCapabilityStartsWithoutTheModel() {
        var arrears = new GuidedTurnDecision.Capability("2", "欠费信息",
            "用户要查现在还欠多少、是否欠费，如「查一下欠费信息」「我家还欠多少水费」，立即调用本能力。不用于查已缴金额或用水量。",
            "", Map.of());
        var usage = new GuidedTurnDecision.Capability("1", "用水信息",
            "用户要查用水量、用水记录或用了多少吨水，如「查一下用水信息」。不用于查欠费或已缴金额。",
            "", Map.of());
        var payment = new GuidedTurnDecision.Capability("3", "缴费信息",
            "用户要查已经交过的水费，如「查一下缴费记录」。不用于查当前欠费、用水量或询问怎么缴费。",
            "", Map.of());
        var decision = AiAgentApplicationServiceImpl.uniqueLiveCapability("呃，查一下欠费信息。", List.of(usage, arrears, payment));
        assertNotNull(decision);
        assertEquals(GuidedTurnDecision.Action.START_CAPABILITY, decision.action());
        assertEquals("2", decision.capabilityId());
    }
}
