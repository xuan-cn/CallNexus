package org.dromara.ai.service.impl;

import org.dromara.ai.service.model.GuidedTurnDecision;

import org.dromara.ai.domain.AiAgent;
import org.dromara.ai.domain.AiAgentBusinessCapability;
import org.dromara.ai.domain.AiModel;
import org.dromara.ai.domain.AiModelProvider;
import org.dromara.ai.domain.AiWorkflow;
import org.dromara.ai.domain.AiWorkflowExecution;
import org.dromara.ai.domain.AiWorkflowVersion;
import org.dromara.ai.domain.request.AiBusinessSubflowPreviewRequest;
import org.dromara.ai.domain.request.AiBusinessSubflowPreviewRequest.HistoryTurn;
import org.dromara.ai.domain.request.AiBoundSubflowPreviewRequest;
import org.dromara.ai.domain.response.AiChatTurnResult;
import org.dromara.ai.domain.response.AiWorkflowTestExecutionResponse;
import org.dromara.ai.mapper.AiAgentMapper;
import org.dromara.ai.mapper.AiAgentBusinessCapabilityMapper;
import org.dromara.ai.mapper.AiModelMapper;
import org.dromara.ai.mapper.AiModelProviderMapper;
import org.dromara.ai.mapper.AiWorkflowExecutionMapper;
import org.dromara.ai.mapper.AiWorkflowMapper;
import org.dromara.ai.mapper.AiWorkflowVersionMapper;
import org.dromara.ai.provider.ChatProvider;
import org.dromara.ai.provider.ChatProviderRegistry;
import org.dromara.ai.provider.ChatResult;
import org.dromara.ai.service.AiWorkflowRuntimeService;
import org.dromara.ai.service.AiAgentApplicationService;
import org.dromara.ai.service.AiAgentApplicationService.PreviewMode;
import org.dromara.ai.service.model.AiBusinessCapabilitySnapshot;
import org.dromara.ai.workflow.handler.SubflowReturnNodeHandler;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("dev")
class AiBusinessSubflowPreviewServiceTest {
    private static final String AREA = "workflow.custom_area";
    private static final String PLACE = "workflow.custom_place";

    @Test
    void discardsUndeclaredOrInventedFields() {
        var decision = AiBusinessSubflowPreviewService.parseDecision("""
            {"action":"CALL","fields":{"area":"东区","place":"阳光花园","workflow.testMode":"阳光花园"}}
            """, "只知道阳光花园", Map.of("area", "片区", "place", "小区名称"), false);

        assertThat(decision.fields()).containsExactlyEntriesOf(Map.of("place", "阳光花园"));
        var labels = AiBusinessSubflowPreviewService.parseDecision("""
            {"action":"CALL","fields":{"片区":"东区","小区名称":"杜撰"}}
            """, "东区今天有停水公告吗", Map.of(AREA, "片区", PLACE, "小区名称"), false);
        assertThat(labels.fields()).containsExactlyEntriesOf(Map.of(AREA, "东区"));
        assertThatThrownBy(() -> AiBusinessSubflowPreviewService.parseDecision(
            "{\"action\":\"CALL\",\"fields\":{}}", "重新查询", Map.of("area", "片区"), true))
            .hasMessageContaining("有效的业务判断");
    }

    @Test
    void asksForEitherFieldThenResumesOrCancelsTheOwnedExecution() {
        var agents = mock(AiAgentMapper.class);
        var models = mock(AiModelMapper.class);
        var providers = mock(AiModelProviderMapper.class);
        var flows = mock(AiWorkflowMapper.class);
        var drafts = mock(AiWorkflowVersionMapper.class);
        var executions = mock(AiWorkflowExecutionMapper.class);
        var runtime = mock(AiWorkflowRuntimeService.class);
        var mainDialogue = mock(AiAgentApplicationService.class);
        var bindings = mock(AiAgentBusinessCapabilityMapper.class);
        var registry = mock(ChatProviderRegistry.class);
        var chat = mock(ChatProvider.class);
        var agent = new AiAgent();
        agent.setEnabled(true);
        agent.setChatModelId(2L);
        var model = new AiModel();
        model.setEnabled(true);
        model.setCapability("CHAT");
        model.setProviderId(3L);
        var provider = new AiModelProvider();
        provider.setEnabled(true);
        provider.setProviderType("TEST");
        when(agents.selectById(1L)).thenReturn(agent);
        when(models.selectById(2L)).thenReturn(model);
        when(providers.selectById(3L)).thenReturn(provider);
        when(registry.get("TEST")).thenReturn(chat);
        var flow = new AiWorkflow();
        flow.setEnabled(true);
        flow.setSceneType(SubflowReturnNodeHandler.SCENE);
        when(flows.selectById(4L)).thenReturn(flow);
        var draft = new AiWorkflowVersion();
        draft.setId(5L);
        draft.setDefinitionJson("""
            {"variables":[{"key":"workflow.custom_area","label":"片区","type":"STRING"},
            {"key":"workflow.custom_place","label":"小区名称","type":"STRING"}]}
            """);
        when(drafts.selectOne(any())).thenReturn(draft);
        var row = new AiWorkflowExecution();
        row.setWorkflowId(4L);
        row.setWorkflowVersionId(5L);
        when(executions.selectOne(any())).thenReturn(row);
        var waiting = new AiWorkflowTestExecutionResponse();
        waiting.setExecutionId("exec");
        waiting.setWaitingToken("token");
        waiting.setStatus(SubflowReturnNodeHandler.WAIT_STATUS);
        waiting.setVariables(Map.of(SubflowReturnNodeHandler.RESULT_KEY,
            Map.of("status", "NEEDS_INPUT", "missingFields", List.of(AREA, PLACE))));
        var completed = new AiWorkflowTestExecutionResponse();
        completed.setExecutionId("exec");
        completed.setStatus("COMPLETED");
        completed.setVariables(Map.of(SubflowReturnNodeHandler.RESULT_KEY, Map.of("status", "SUCCESS", "details", "模拟完成")));
        var cancelled = new AiWorkflowTestExecutionResponse();
        cancelled.setExecutionId("exec");
        cancelled.setStatus("TERMINATED");
        when(runtime.startSubflowPreview(eq(4L), any(), any())).thenReturn(waiting);
        when(runtime.startSubflowPreview(eq(4L), any(), org.mockito.ArgumentMatchers.argThat(start ->
            Map.of(AREA, "东区").equals(start.getVariables())))).thenReturn(completed);
        when(runtime.execution("exec")).thenReturn(waiting);
        when(runtime.resumeSubflowPreview(eq("exec"), any(), eq(Map.of(PLACE, "阳光花园")))).thenReturn(completed);
        when(runtime.cancelSubflowPreview("exec", "token")).thenReturn(cancelled);
        when(mainDialogue.previewMainDialogue(eq(1L), any(), any(), eq(PreviewMode.GREETING)))
            .thenReturn(new AiChatTurnResult(null, "您好，有什么可以帮您？", "MODEL"));
        when(mainDialogue.previewMainDialogue(eq(1L), any(), any(), eq(PreviewMode.CHANGED_INTENT)))
            .thenReturn(new AiChatTurnResult(null, "您想反映什么情况？", "MODEL"));
        when(mainDialogue.previewMainDialogue(eq(1L), eq("如何办理？"), any(), eq(PreviewMode.CHAT)))
            .thenReturn(new AiChatTurnResult(null, "请先填写申请表。", "FAQ_EXACT"));
        when(chat.chat(any())).thenReturn(
            new ChatResult("{\"action\":\"CALL\",\"fields\":{}}", null, null),
            new ChatResult("{}", null, null),
            new ChatResult("{\"action\":\"PROVIDE\",\"fields\":{\"workflow.custom_place\":\"阳光花园\"}}", null, null),
            new ChatResult("{\"action\":\"SWITCH\",\"fields\":{}}", null, null),
            new ChatResult("{\"action\":\"NONE\",\"fields\":{}}", null, null),
            new ChatResult("{\"action\":\"CALL\",\"fields\":{}}", null, null),
            new ChatResult("{\"片区\":\"东区\"}", null, null));
        var service = new AiBusinessSubflowPreviewService(agents, models, providers, flows, drafts, executions, registry, runtime, mainDialogue,
            bindings);

        var greeting = service.turn(1L, 6L, request("你好。", null, null));
        assertThat(greeting.reply()).isEqualTo("您好，有什么可以帮您？");
        assertThat(greeting.execution()).isNull();

        var first = service.turn(1L, 6L, request("查停水公告", null, null));
        assertThat(first.action()).isEqualTo("NEEDS_INPUT");
        assertThat(first.reply()).contains("片区或小区名称");
        assertThat(first.passedFields()).isEmpty();

        var waitingGreeting = service.turn(1L, 6L, request("您好！", "exec", "token"));
        assertThat(waitingGreeting.reply()).contains("您好", "片区或小区名称");
        assertThat(waitingGreeting.execution()).isSameAs(waiting);
        verify(runtime, never()).clarifySubflowPreview(any(), any(), any());
        assertThatThrownBy(() -> service.turn(1L, 6L, request("阳光花园", "exec", "stale")))
            .hasMessageContaining("已失效");
        assertThat(service.turn(1L, 6L, request("区不清楚，阳光花园", "exec", "token")).action()).isEqualTo("SUCCESS");
        var switchRequest = request("我不查了，要投诉", "exec", "token");
        var switched = service.turn(1L, 6L, switchRequest);
        assertThat(switched.action()).isEqualTo("RETURN_TO_DIALOGUE");
        assertThat(switched.reply()).isEqualTo("您想反映什么情况？");
        assertThat(switched.execution()).isSameAs(cancelled);
        var order = org.mockito.Mockito.inOrder(runtime, mainDialogue);
        order.verify(runtime).cancelSubflowPreview("exec", "token");
        order.verify(mainDialogue).previewMainDialogue(1L, switchRequest.message(), switchRequest.history(), PreviewMode.CHANGED_INTENT);
        assertThat(service.turn(1L, 6L, request("如何办理？", null, null)).replySource()).isEqualTo("FAQ_EXACT");
        var direct = service.turn(1L, 6L, request("东区今天有停水公告吗", null, null));
        assertThat(direct.action()).isEqualTo("SUCCESS");
        assertThat(direct.passedFields()).containsExactlyEntriesOf(Map.of("片区", "东区"));
        verify(runtime, never()).terminate(any(), any());

        var binding = new AiAgentBusinessCapability();
        binding.setId(31L);
        binding.setWorkflowId(4L);
        binding.setWorkflowVersionId(5L);
        binding.setCapabilityName("已保存公告");
        binding.setTriggerGuidance("公告");
        binding.setInputGuidance("地区按原话");
        binding.setFallbackAction("RETURN_TO_DIALOGUE");
        binding.setEnabled(true);
        when(bindings.selectList(any())).thenReturn(List.of(binding));
        draft.setWorkflowId(4L);
        draft.setStatus("PUBLISHED");
        when(drafts.selectById(5L)).thenReturn(draft);
        var snapshot = new AiBusinessCapabilitySnapshot("已保存公告", "公告", "地区按原话", "RETURN_TO_DIALOGUE", 31L);
        when(runtime.startBoundSubflowPreview(eq(4L), eq(5L), any(), eq(snapshot))).thenReturn(waiting);
        when(runtime.boundSubflowPreviewSnapshot("exec")).thenReturn(snapshot);
        when(chat.chat(any())).thenReturn(
            new ChatResult("{\"action\":\"CALL\",\"fields\":{\"workflow.custom_area\":\"东区\"}}", null, null),
            new ChatResult("{\"action\":\"PROVIDE\",\"fields\":{\"workflow.custom_place\":\"阳光花园\"}}", null, null));
        assertThat(service.boundTurn(1L, 6L, new AiBoundSubflowPreviewRequest("查东区公告", "new", null, null, List.of()))
            .execution()).isSameAs(waiting);
        verify(runtime).startBoundSubflowPreview(eq(4L), eq(5L), any(), eq(snapshot));
        binding.setEnabled(false);
        binding.setWorkflowVersionId(9L);
        draft.setStatus("ARCHIVED");
        draft.setPublishedAt(java.time.LocalDateTime.now());
        assertThat(service.boundTurn(1L, 6L, new AiBoundSubflowPreviewRequest("阳光花园", "resume", "exec", "token", List.of()))
            .action()).isEqualTo("SUCCESS");
        var disabled = service.boundTurn(1L, 6L, new AiBoundSubflowPreviewRequest("你好", "disabled", null, null, List.of()));
        assertThat(disabled.action()).isEqualTo("NO_MATCH");
        assertThat(disabled.execution()).isNull();
        var voz = service.voiceTurn(1L, "call-1", new AiBoundSubflowPreviewRequest("你好", "voice-fallback", null, null, List.of()));
        assertThat(voz.action()).isEqualTo("NO_MATCH");
        assertThat(voz.reply()).isNull();

        binding.setEnabled(true);
        binding.setWorkflowVersionId(5L);
        var otherWorkflow = new AiWorkflow();
        otherWorkflow.setEnabled(true);
        otherWorkflow.setSceneType(SubflowReturnNodeHandler.SCENE);
        var otherVersion = new AiWorkflowVersion();
        otherVersion.setId(7L);
        otherVersion.setWorkflowId(8L);
        otherVersion.setStatus("PUBLISHED");
        otherVersion.setDefinitionJson("{\"variables\":[]}");
        var otherBinding = new AiAgentBusinessCapability();
        otherBinding.setId(32L);
        otherBinding.setEnabled(true);
        otherBinding.setWorkflowId(8L);
        otherBinding.setWorkflowVersionId(7L);
        otherBinding.setCapabilityName("查个人水费");
        otherBinding.setTriggerGuidance("查个人账单");
        otherBinding.setFallbackAction("HANDOFF_REQUIRED");
        when(flows.selectById(8L)).thenReturn(otherWorkflow);
        when(drafts.selectById(7L)).thenReturn(otherVersion);
        when(bindings.selectList(any())).thenReturn(List.of(binding, otherBinding));
        var feeSnapshot = new AiBusinessCapabilitySnapshot("查个人水费", "查个人账单", null, "HANDOFF_REQUIRED", 32L);
        when(runtime.startBoundSubflowPreview(eq(8L), eq(7L), any(), eq(feeSnapshot))).thenReturn(completed);
        when(chat.chat(any())).thenReturn(
            new ChatResult("{\"matches\":[\"31\",\"32\"],\"fields\":{}}", null, null),
            new ChatResult("{\"matches\":[\"32\"],\"fields\":{}}", null, null),
            new ChatResult("{\"action\":\"SWITCH\",\"fields\":{}}", null, null),
            new ChatResult("{\"matches\":[\"32\"],\"fields\":{}}", null, null));

        var choice = service.boundTurn(1L, 6L, new AiBoundSubflowPreviewRequest("查水费和停水公告", "choice", null, null, List.of()));
        assertThat(choice.action()).isEqualTo("CHOOSE_CAPABILITY");
        assertThat(choice.reply()).contains("已保存公告", "查个人水费");
        assertThat(choice.execution()).isNull();
        verify(runtime, never()).startBoundSubflowPreview(eq(8L), any(), any(), any());
        var selected = service.boundTurn(1L, 6L, new AiBoundSubflowPreviewRequest("先查水费", "select", null, null,
            List.of(new HistoryTurn("查水费和停水公告", choice.reply()))));
        assertThat(selected.capabilityName()).isEqualTo("查个人水费");
        assertThat(selected.action()).isEqualTo("SUCCESS");

        var originalWait = new AiWorkflowTestExecutionResponse();
        originalWait.setExecutionId("switch-exec");
        originalWait.setWaitingToken("switch-token");
        originalWait.setStatus(SubflowReturnNodeHandler.WAIT_STATUS);
        originalWait.setVariables(waiting.getVariables());
        when(runtime.execution("switch-exec")).thenReturn(originalWait);
        when(runtime.boundSubflowPreviewSnapshot("switch-exec")).thenReturn(snapshot);
        when(runtime.cancelSubflowPreview("switch-exec", "switch-token")).thenReturn(cancelled);
        var switchedCapability = service.boundTurn(1L, 6L, new AiBoundSubflowPreviewRequest(
            "不查公告了，帮我查个人水费", "change", "switch-exec", "switch-token", List.of()));
        assertThat(switchedCapability.capabilityName()).isEqualTo("查个人水费");
        assertThat(switchedCapability.action()).isEqualTo("SUCCESS");
        var switchOrder = org.mockito.Mockito.inOrder(runtime);
        switchOrder.verify(runtime).cancelSubflowPreview("switch-exec", "switch-token");
        switchOrder.verify(runtime).startBoundSubflowPreview(eq(8L), eq(7L), any(), eq(feeSnapshot));
        when(chat.chat(any())).thenReturn(new ChatResult("{\"matches\":[\"32\"],\"fields\":{}}", null, null));
        when(runtime.startVoiceSubflow(eq(8L), eq(7L), any(), eq(feeSnapshot), eq("call-1"))).thenReturn(completed);
        assertThat(service.executeVoiceCapability(1L, "call-1", "东区", "invalid",
            new GuidedTurnDecision(GuidedTurnDecision.Action.START_CAPABILITY, null, null, null, null, null, null,
                "32", "查询水费", Map.of()))).isNull();
        assertThat(service.executeVoiceCapability(1L, "call-1", "帮我查水费", "invalid",
            new GuidedTurnDecision(GuidedTurnDecision.Action.START_CAPABILITY, null, null, null, null, null, null,
                "unknown", "帮我查水费", Map.of()))).isNull();
        var voice = service.executeVoiceCapability(1L, "call-1", "帮我查水费", "outbound-voice",
            new GuidedTurnDecision(GuidedTurnDecision.Action.START_CAPABILITY, null, null, null, null, null, null,
                "32", "帮我查水费", Map.of()));
        assertThat(voice.action()).isEqualTo("SUCCESS");
        assertThat(voice.capabilityName()).isEqualTo("查个人水费");
        verify(runtime).startVoiceSubflow(eq(8L), eq(7L), any(), eq(feeSnapshot), eq("call-1"));

        var confirmed = service.executeConfirmedVoiceCapability(1L, "call-1", "是的。", "voice-confirmed",
            new GuidedTurnDecision(GuidedTurnDecision.Action.ASK_CAPABILITY_CONFIRMATION, "您是想查个人水费吗？",
                Map.of(), null, null, null, null, "32", null, Map.of()), "查那个费用");
        assertThat(confirmed.action()).isEqualTo("SUCCESS");
        assertThat(confirmed.capabilityName()).isEqualTo("查个人水费");
        assertThat(service.executeConfirmedVoiceCapability(1L, "call-1", "是的。", "voice-unbound",
            new GuidedTurnDecision(GuidedTurnDecision.Action.ASK_CAPABILITY_CONFIRMATION, "您要查询吗？",
                Map.of(), null, null, null, null, "unknown", null, Map.of()), "查一下")).isNull();
    }

    private AiBusinessSubflowPreviewRequest request(String message, String executionId, String token) {
        return new AiBusinessSubflowPreviewRequest(4L, "查公告", "只在用户请求公告时触发", message, "turn", executionId, token,
            List.of(new HistoryTurn("查一下公告", "请提供查询位置。")));
    }
}
