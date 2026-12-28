package org.dromara.ai.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("dev")
class GuidedReplyDeltaTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final ArrayList<String> replies = new ArrayList<>();
    private final GuidedReplyDelta delta = new GuidedReplyDelta(mapper, replies::add);

    @Test
    void splitStringsAndEscapesOnlyPreviewOnceBeforeSummary() {
        String prefix = "{\"action\":\"COLLECT\",\"reply\":\"您指的是\\\"室内\\\"吗？";
        prefix.chars().forEach(c -> delta.accept(Character.toString(c)));
        assertThat(replies).isEmpty();
        delta.accept("\"");
        assertThat(replies).containsExactly("您指的是\"室内\"吗？");
        delta.accept(",\"ticketSummary\":\"漏水\"}");
        assertThat(replies).hasSize(1);
    }

    @Test
    void noPreviewForActionsOrNestedFields() {
        for (String value : new String[]{
            "{\"action\":\"TRANSFER\",\"reply\":\"请稍候\"}",
            "{\"action\":\"START_CAPABILITY\",\"reply\":\"请提供户号\"}",
            "{\"action\":\"CHAT\",\"updates\":{\"reply\":\"内部字段\"}}",
            "{\"action\":\"CHAT\",\"reply\":\"<think>分析</think>\"}",
            "{\"action\":\"CHAT\",\"reply\":\"未完成"}) {
            new GuidedReplyDelta(mapper, replies::add).accept(value);
        }
        assertThat(replies).isEmpty();
    }

    @Test
    void previewCannotAuthorizeDuplicateAction() {
        String value = "{\"action\":\"CHAT\",\"reply\":\"您好\",\"action\":\"END_CALL\"}";
        delta.accept(value);
        assertThat(replies).containsExactly("您好");
        assertThatThrownBy(() -> AiAgentApplicationServiceImpl.parseGuidedDecision(mapper, value))
            .isInstanceOf(com.fasterxml.jackson.core.JsonProcessingException.class);
    }
}
