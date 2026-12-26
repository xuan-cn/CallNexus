package org.dromara.ai.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("dev")
class GuidedDecisionParsingTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final String json = "{\"action\":\"CHAT\",\"reply\":\"ok\"}";

    @Test
    void acceptsPlainAndFencedDecisions() throws Exception {
        var expected = AiAgentApplicationServiceImpl.parseGuidedDecision(mapper, json);
        assertThat(expected.reply()).isEqualTo("ok");
        assertThat(AiAgentApplicationServiceImpl.parseGuidedDecision(mapper, "```json\n" + json + "\n```")).isEqualTo(expected);
    }

    @Test
    void rejectsMissingActionAndMultipleDecisions() {
        for (String invalid : new String[] {null, "null", "{}", json + json, "explanation " + json}) {
            assertThatThrownBy(() -> AiAgentApplicationServiceImpl.parseGuidedDecision(mapper, invalid))
                .isInstanceOfAny(IllegalArgumentException.class, com.fasterxml.jackson.core.JsonProcessingException.class);
        }
    }
}
