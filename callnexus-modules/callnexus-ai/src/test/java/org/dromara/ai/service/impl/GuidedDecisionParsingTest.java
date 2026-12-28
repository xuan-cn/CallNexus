package org.dromara.ai.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.dromara.ai.domain.AiModel;
import org.dromara.ai.provider.*;
import org.dromara.ai.service.model.GuidedTurnDecision;
import org.dromara.common.core.exception.ServiceException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.mockito.ArgumentCaptor;
import static org.mockito.Mockito.*;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("dev")
class GuidedDecisionParsingTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final String json = "{\"action\":\"CHAT\",\"reply\":\"ok\"}";

    @Test
    void directPhrasesNeedOneExplicitWholeMatch() {
        var first = new GuidedTurnDecision.Capability("a", "查询", "不要查明细\n直接触发：查进度、查一下进度、1234", "", Map.of());
        var second = new GuidedTurnDecision.Capability("b", "其他", "直接触发:查进度", "", Map.of());
        var options = List.of(first, second);
        var hit = AiAgentApplicationServiceImpl.directCapability("查一下进度。", options);
        assertThat(hit.action()).isEqualTo(GuidedTurnDecision.Action.START_CAPABILITY);
        assertThat(hit.capabilityId()).isEqualTo("a");
        assertThat(hit.capabilityRequestQuote()).isEqualTo("查一下进度。");
        assertThat(hit.capabilityFields()).isEmpty();
        for (String phrase : List.of("查进度", "不要查一下进度", "查明细", "1234。", "查一下进度，转人工")) {
            assertThat(AiAgentApplicationServiceImpl.directCapability(phrase, options)).isNull();
        }
    }

    private final ChatRequest request = new ChatRequest(null, new AiModel(),
        List.of(new ChatMessage("user", "test")), BigDecimal.ONE, 256, true);

    @Test
    void correctsOnlyTheDecisionAndPreservesTheUserTurn() {
        var client = mock(ChatProvider.class);
        when(client.chat(any())).thenReturn(new ChatResult("invalid", 1, 1), new ChatResult(json, 1, 1));
        assertThat(AiAgentApplicationServiceImpl.requestDecision(mapper, client, request, 1L).reply()).isEqualTo("ok");
        var calls = ArgumentCaptor.forClass(ChatRequest.class);
        verify(client, times(2)).chat(calls.capture());
        assertThat(calls.getValue().messages()).hasSize(2).endsWith(request.messages().get(0));
        assertThat(calls.getValue().temperature()).isEqualTo(BigDecimal.ZERO);
        assertThat(calls.getValue().jsonObject()).isTrue();
        assertThat(request.messages()).hasSize(1);
    }

    @Test
    void stopsAfterOneCorrectionAndNeverRetriesTransportFailures() {
        var client = mock(ChatProvider.class);
        when(client.chat(any())).thenReturn(new ChatResult("{}", 1, 1));
        assertThatThrownBy(() -> AiAgentApplicationServiceImpl.requestDecision(mapper, client, request, 1L))
            .isInstanceOf(ServiceException.class);
        verify(client, times(2)).chat(any());
        var failed = mock(ChatProvider.class);
        when(failed.chat(any())).thenThrow(new ServiceException("offline"));
        assertThatThrownBy(() -> AiAgentApplicationServiceImpl.requestDecision(mapper, failed, request, 1L))
            .isInstanceOf(ServiceException.class);
        verify(failed).chat(any());
    }

    @Test
    void acceptsPlainAndFencedDecisions() throws Exception {
        var expected = AiAgentApplicationServiceImpl.parseGuidedDecision(mapper, json);
        assertThat(expected.reply()).isEqualTo("ok");
        assertThat(AiAgentApplicationServiceImpl.parseGuidedDecision(mapper, "```json\n" + json + "\n```")).isEqualTo(expected);
    }

    @Test
    void speaksOnlyAfterChatReplyAndActionAreComplete() {
        assertThat(AiAgentApplicationServiceImpl.earlySpeakableReply("{\"reply\":\"请携带申请表。\"")).isNull();
        assertThat(AiAgentApplicationServiceImpl.earlySpeakableReply(
            "{\"reply\":\"请携带申请表。\",\"action\":\"COLLECT\"}")).isNull();
        assertThat(AiAgentApplicationServiceImpl.earlySpeakableReply(
            "{\"reply\":\"请携带申请表。\",\"action\":\"CHAT\"}")).isEqualTo("请携带申请表。");
    }

    @Test
    void speaksStrictFallbackOnlyForClearKnowledgeMisses() {
        assertThat(AiAgentApplicationServiceImpl.strictKnowledgeDirect(
            org.dromara.ai.service.model.GuidedTurnRouting.Path.KNOWLEDGE_RETRIEVAL,
            "什么是自来水", "STRICT", "抱歉，当前知识库中没有找到可以支持该问题的内容。",
            false, false, null)).isTrue();
        assertThat(AiAgentApplicationServiceImpl.strictKnowledgeDirect(
            org.dromara.ai.service.model.GuidedTurnRouting.Path.KNOWLEDGE_RETRIEVAL,
            "家里漏水了", "STRICT", "抱歉，当前知识库中没有找到可以支持该问题的内容。",
            false, false, null)).isFalse();
        assertThat(AiAgentApplicationServiceImpl.strictKnowledgeDirect(
            org.dromara.ai.service.model.GuidedTurnRouting.Path.LIVE_QUERY,
            "帮我查一下水费", "STRICT", "抱歉，当前知识库中没有找到可以支持该问题的内容。",
            false, false, null)).isFalse();
        assertThat(AiAgentApplicationServiceImpl.strictKnowledgeDirect(
            org.dromara.ai.service.model.GuidedTurnRouting.Path.KNOWLEDGE_RETRIEVAL,
            "什么是自来水", "STRICT", "抱歉，当前知识库中没有找到可以支持该问题的内容。",
            true, false, null)).isFalse();
    }

    @Test
    void rejectsMissingActionAndMultipleDecisions() {
        for (String invalid : new String[] {null, "null", "{}", json + json, "explanation " + json}) {
            assertThatThrownBy(() -> AiAgentApplicationServiceImpl.parseGuidedDecision(mapper, invalid))
                .isInstanceOfAny(IllegalArgumentException.class, com.fasterxml.jackson.core.JsonProcessingException.class);
        }
    }
}
