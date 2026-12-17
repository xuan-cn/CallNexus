package org.dromara.ai.service.impl;

import org.dromara.ai.domain.AiAgent;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@Tag("dev")
class TicketAnalysisRoutingTest {
    private final AiAgent agent = new AiAgent();

    @Test
    void inheritsUntilOverridden() {
        agent.setChatModelId(8L);
        agent.setMaxOutputTokens(2048);
        assertEquals("8:2048", TicketAnalysisRouting.execute(agent, (id, n) -> id + ":" + n));
        agent.setTicketAnalysisModelId(32L);
        assertEquals("32:2048", TicketAnalysisRouting.execute(agent, (id, n) -> id + ":" + n));
        agent.setTicketAnalysisMaxTokens(4096);
        assertEquals("32:4096", TicketAnalysisRouting.execute(agent, (id, n) -> id + ":" + n));
        assertEquals(8L, agent.getChatModelId());
    }

    @Test
    void retryIsOptInAndNeverRepeatsSameModel() {
        agent.setChatModelId(8L);
        agent.setMaxOutputTokens(2048);
        agent.setTicketAnalysisModelId(32L);
        agent.setTicketAnalysisMaxTokens(4096);
        var calls = new ArrayList<String>();
        Runnable run = () -> TicketAnalysisRouting.execute(agent, (id, n) -> {
            calls.add(id + ":" + n);
            throw new IllegalStateException();
        });
        assertThrows(IllegalStateException.class, run::run);
        assertEquals(List.of("32:4096"), calls);
        calls.clear();
        agent.setTicketAnalysisFallback(true);
        assertThrows(IllegalStateException.class, run::run);
        assertEquals(List.of("32:4096", "8:2048"), calls);
        calls.clear();
        agent.setTicketAnalysisModelId(8L);
        assertThrows(IllegalStateException.class, run::run);
        assertEquals(List.of("8:4096"), calls);
    }
}
