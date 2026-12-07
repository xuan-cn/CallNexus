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
    void returnsMissingFieldWithoutSpeakingAndRejectsLiveExecution() throws Exception {
        var node = new ObjectMapper().readTree("""
            {"config":{"returnStatus":"NEEDS_INPUT","missingField":"workflow.custom_unit",
            "returnText":"Missing for {{workflow.custom_place}}"}}
            """);
        var handler = new SubflowReturnNodeHandler(new AiWorkflowTemplateResolver());
        var variables = Map.<String, Object>of("workflow.custom_place", "Example location");
        var result = handler.execute(new AiWorkflowNodeContext(node, variables, null, null, "TEST"));
        assertThat(result.output()).isNull();
        assertThat(result.variableUpdates()).containsEntry(SubflowReturnNodeHandler.RESULT_KEY,
            Map.of("status", "NEEDS_INPUT", "details", "Missing for Example location", "missingFields", List.of("workflow.custom_unit")));
        assertThatThrownBy(() -> handler.execute(new AiWorkflowNodeContext(node, variables, null, null, "VOICE_INBOUND")))
            .isInstanceOf(ServiceException.class);
    }
}
