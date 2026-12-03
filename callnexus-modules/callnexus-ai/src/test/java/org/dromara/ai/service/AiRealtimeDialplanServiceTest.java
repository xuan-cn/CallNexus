package org.dromara.ai.service;

import org.dromara.ai.config.AiKnowledgeProperties;
import org.dromara.ai.domain.AiAgent;
import org.dromara.ai.mapper.AiAgentMapper;
import org.dromara.ai.realtime.AiRealtimeTokenService;
import org.dromara.license.LicenseFeatureGate;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AiRealtimeDialplanServiceTest {
    @Test
    void directAgentOpeningIsOwnedByTheRealtimeSession() {
        var properties = new AiKnowledgeProperties();
        properties.setRealtimeEnabled(true);
        properties.setRealtimeTransport("UNIMRCP");
        var agents = mock(AiAgentMapper.class);
        var agent = new AiAgent();
        agent.setWelcomeMessage("Welcome");
        when(agents.selectOne(any())).thenReturn(agent);
        var service = new AiRealtimeDialplanService(properties, agents, mock(AiSpeechProviderSelector.class),
            mock(AiRealtimeTokenService.class), mock(LicenseFeatureGate.class));

        String xml = service.renderDirectAgent("000000", 21L, 1L, "ai", "default", null);

        assertTrue(xml.contains("callnexus_ai_opening_preplayed=false"));
        assertTrue(xml.contains("callnexus_ai_transport=UNIMRCP"));
        assertTrue(xml.contains("application=\"park\""));
        assertFalse(xml.contains("application=\"speak\""));
        assertFalse(xml.contains("Welcome"));
    }
}
