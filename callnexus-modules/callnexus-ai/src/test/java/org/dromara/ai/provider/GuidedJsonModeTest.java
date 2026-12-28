package org.dromara.ai.provider;

import org.dromara.ai.domain.AiModel;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("dev")
class GuidedJsonModeTest {
    @Test
    void jsonModeOnlyForExplicitJsonRequests() {
        var client = new OpenAiCompatibleChatProvider();
        var model = new AiModel();
        var chat = new ChatRequest(null, model, List.of(), null, 128);
        var decision = new ChatRequest(null, model, List.of(), null, 128, true);
        assertThat(client.body(chat, false)).doesNotContainKey("response_format");
        assertThat(client.body(decision, true)).containsEntry("response_format", Map.of("type", "json_object"));
        assertThat(client.body(decision, false)).containsEntry("response_format", Map.of("type", "json_object"));
    }
}
