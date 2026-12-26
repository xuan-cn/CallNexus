package org.dromara.ai.workflow;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.dromara.ai.workflow.handler.SubflowReturnNodeHandler;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("dev")
class SubflowReturnNodeHandlerTest {
    @Test
    void generatesOnlyForLiveSuccessAndChecksNumbers() throws Exception {
        var node = new ObjectMapper().readTree("""
            {"config":{"returnStatus":"SUCCESS","replyMode":"AI","replyReference":"workflow.custom_result",
            "replyPrompt":"简短播报","returnText":"{{workflow.custom_result}}"}}
            """);
        var replies = org.mockito.Mockito.mock(SubflowReplyGenerator.class);
        var handler = new SubflowReturnNodeHandler(new AiWorkflowTemplateResolver(), replies);
        var variables = Map.<String, Object>of("workflow.custom_result", "余额0元");
        SubflowReturnNodeHandler.validate(node.path("config"), variables.keySet());
        assertThatThrownBy(() -> SubflowReturnNodeHandler.validate(node.path("config"), java.util.Set.of()))
            .isInstanceOf(ServiceException.class);
        handler.execute(new AiWorkflowNodeContext(node, variables, null, 1L, "TEST"));
        org.mockito.Mockito.verifyNoInteractions(replies);
        org.mockito.Mockito.when(replies.generate(1L, "简短播报", "余额0元", "余额0元")).thenReturn("余额0元，请充值。");
        var result = handler.execute(new AiWorkflowNodeContext(node, variables, null, 1L, "VOICE_SUBFLOW"));
        assertThat(result.variableUpdates()).containsEntry(SubflowReturnNodeHandler.RESULT_KEY,
            Map.of("status", "SUCCESS", "details", "余额0元，请充值。", "missingFields", List.of()));
        assertThat(SubflowReplyGenerator.usable("余额0元，请充值。", "余额0元")).isTrue();
        assertThat(SubflowReplyGenerator.usable("余额10元。", "余额0元")).isFalse();
        assertThat(SubflowReplyGenerator.usable("余额1元。", "余额-1元")).isFalse();
    }

    @Test
    void returnsMissingFieldWithoutSpeakingAndRejectsLiveExecution() throws Exception {
        var node = new ObjectMapper().readTree("""
            {"config":{"returnStatus":"NEEDS_INPUT","missingField":"workflow.custom_unit",
            "returnText":"Missing for {{workflow.custom_place}}"}}
            """);
        var handler = new SubflowReturnNodeHandler(new AiWorkflowTemplateResolver(), org.mockito.Mockito.mock(SubflowReplyGenerator.class));
        var variables = Map.<String, Object>of("workflow.custom_place", "Example location");
        var result = handler.execute(new AiWorkflowNodeContext(node, variables, null, null, "TEST"));
        assertThat(result.output()).isNull();
        assertThat(result.variableUpdates()).containsEntry(SubflowReturnNodeHandler.RESULT_KEY,
            Map.of("status", "NEEDS_INPUT", "details", "Missing for Example location", "missingFields", List.of("workflow.custom_unit")));
        assertThatThrownBy(() -> handler.execute(new AiWorkflowNodeContext(node, variables, null, null, "VOICE_INBOUND")))
            .isInstanceOf(ServiceException.class);
    }
}
