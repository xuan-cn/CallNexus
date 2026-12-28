package org.dromara.ai.workflow;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.dromara.ai.workflow.handler.BusinessServiceNodeHandler;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@org.junit.jupiter.api.Tag("dev")
class BusinessServiceNodeHandlerTest {
    @Test
    void mapsOnlyConfiguredDataAndDoesNotCallTheServiceInPreview() throws Exception {
        var service = mock(AiWorkflowBusinessService.class);
        when(service.descriptor()).thenReturn(new AiWorkflowBusinessService.Descriptor("example", "Example",
            Map.of("accountNo", "Account"), Map.of("announcement", "Announcement"), Map.of("amount", "Amount")));
        when(service.query(Map.of("accountNo", "0012"))).thenReturn(
            new AiWorkflowBusinessService.Result(AiWorkflowBusinessService.Status.SUCCESS,
                Map.of("announcement", "Public result", "private", "Hidden", "amount", "0")));
        var handler = new BusinessServiceNodeHandler(List.of(service));
        var node = new ObjectMapper().readTree("""
            {"config":{"serviceCode":"example","inputs":{"accountNo":"workflow.custom_account"},
             "outputs":{"announcement":"workflow.custom_result"}}}
            """);
        handler.validate(node.path("config"), Set.of("workflow.custom_account", "workflow.custom_result"));
        assertThatThrownBy(() -> handler.validate(node.path("config"), Set.of("workflow.custom_account")))
            .hasMessageContaining("文本变量");
        var variables = Map.<String, Object>of("workflow.custom_account", "0012", "workflow.custom_result", "old");
        for (String channel : List.of("TEST", "VOICE_SUBFLOW")) {
            var missing = handler.execute(new AiWorkflowNodeContext(node, Map.of("workflow.custom_account", " "), null, 1L, channel));
            assertThat(missing.branchValue()).isEqualTo("NEEDS_INPUT");
            assertThat(missing.variableUpdates()).containsExactlyEntriesOf(Map.of("workflow.custom_result", ""));
        }
        var preview = handler.execute(new AiWorkflowNodeContext(node, variables, null, 1L, "TEST"));
        assertThat(preview.branchValue()).isEqualTo("TEMP_FAILURE");
        assertThat(preview.variableUpdates()).containsExactlyEntriesOf(Map.of("workflow.custom_result", ""));
        org.mockito.Mockito.verify(service, org.mockito.Mockito.never()).query(org.mockito.ArgumentMatchers.anyMap());
        var live = handler.execute(new AiWorkflowNodeContext(node, variables, null, 1L, "VOICE_SUBFLOW"));
        assertThat(live.branchValue()).isEqualTo("SUCCESS");
        assertThat(live.variableUpdates()).containsExactlyEntriesOf(Map.of("workflow.custom_result", "Public result"));
        ((com.fasterxml.jackson.databind.node.ObjectNode) node.at("/config/outputs")).put("amount", "workflow.custom_amount");
        handler.validate(node.path("config"), Set.of("workflow.custom_account", "workflow.custom_result", "workflow.custom_amount"));
        var context = new AiWorkflowNodeContext(node, variables, null, 1L, "VOICE_SUBFLOW");
        assertThat(handler.execute(context).variableUpdates()).containsEntry("workflow.custom_amount", "0");
        when(service.query(Map.of("accountNo", "0012"))).thenReturn(new AiWorkflowBusinessService.Result(AiWorkflowBusinessService.Status.TEMP_FAILURE));
        assertThat(handler.execute(context).variableUpdates()).containsEntry("workflow.custom_amount", "");
        when(service.query(Map.of("accountNo", "0012"))).thenThrow(new IllegalStateException("timeout"));
        var failure = handler.execute(context);
        assertThat(failure.branchValue()).isEqualTo("TEMP_FAILURE");
        assertThat(failure.variableUpdates()).containsEntry("workflow.custom_amount", "")
            .containsEntry("workflow.custom_result", "");
    }
}
