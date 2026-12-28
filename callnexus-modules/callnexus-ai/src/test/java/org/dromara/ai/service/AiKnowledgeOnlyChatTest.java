package org.dromara.ai.service;

import org.dromara.ai.domain.*;
import org.dromara.ai.domain.request.AiBusinessSubflowPreviewRequest.HistoryTurn;
import org.dromara.ai.service.AiAgentApplicationService.PreviewMode;
import org.dromara.ai.mapper.*;
import org.dromara.ai.provider.*;
import org.dromara.ai.vector.VectorStore;
import org.dromara.ai.service.impl.AiAgentApplicationServiceImpl;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

@Tag("dev")
class AiKnowledgeOnlyChatTest {
    private final AiAgentMapper agents = mock(AiAgentMapper.class);
    private final AiAgentKnowledgeBaseMapper bindings = mock(AiAgentKnowledgeBaseMapper.class);
    private final AiKnowledgeBaseMapper bases = mock(AiKnowledgeBaseMapper.class);
    private final AiKnowledgeFaqMapper faqs = mock(AiKnowledgeFaqMapper.class);
    private final AiKnowledgeFaqVersionMapper versions = mock(AiKnowledgeFaqVersionMapper.class);
    private final AiConversationMapper conversations = mock(AiConversationMapper.class);
    private final AiMessageMapper messages = mock(AiMessageMapper.class);
    private final ChatProviderRegistry chat = mock(ChatProviderRegistry.class);
    private final AiModelMapper models = mock(AiModelMapper.class);
    private final AiModelProviderMapper providers = mock(AiModelProviderMapper.class);
    private final AiFaqLearningApplicationService learning = mock(AiFaqLearningApplicationService.class);
    private final EmbeddingProviderRegistry embeddings = mock(EmbeddingProviderRegistry.class);
    private final VectorStore vectors = mock(VectorStore.class);
    private final AiAgentApplicationServiceImpl service = new AiAgentApplicationServiceImpl(agents, bindings, bases, faqs, versions,
        mock(AiKnowledgeFaqAliasMapper.class), models, providers, conversations, messages,
        mock(AiMessageCitationMapper.class), mock(AiModelUsageMapper.class), embeddings, chat,
        vectors, learning, mock(org.springframework.jdbc.core.JdbcTemplate.class), mock(AiAgentBusinessCapabilityMapper.class));
    private AiAgent setup(String policy) {
        var agent = new AiAgent(); agent.setId(8L); agent.setEnabled(true); agent.setRetrievalFailurePolicy(policy);
        agent.setFaqScoreThreshold(new BigDecimal("0.8")); agent.setScoreThreshold(new BigDecimal("0.8"));
        when(agents.selectById(8L)).thenReturn(agent);
        when(conversations.insert(any(AiConversation.class))).thenAnswer(call -> { ((AiConversation) call.getArgument(0)).setId(99L); return 1; });
        when(messages.insert(any(AiMessage.class))).thenAnswer(call -> { ((AiMessage) call.getArgument(0)).setId(100L); return 1; });
        return agent;
    }
    private void stubExactFaq(AiKnowledgeFaq faq, AiKnowledgeFaqVersion version) {
        faq.setEnabled(true);
        faq.setStatus("READY");
        version.setFaqId(faq.getId());
        when(versions.selectList(any())).thenReturn(List.of(version));
        when(faqs.selectById(faq.getId())).thenReturn(faq);
    }

    private ChatProvider setupLearning() {
        var agent = setup("FALLBACK_MODEL");
        agent.setFaqLearningEnabled(true);
        agent.setFaqLearningKnowledgeBaseId(1L);
        agent.setHistoryMessageLimit(0);
        agent.setTopK(3);
        agent.setChatModelId(9L);
        var binding = new AiAgentKnowledgeBase(); binding.setKnowledgeBaseId(1L);
        binding.setPriority(1);
        var base = new AiKnowledgeBase(); base.setId(1L); base.setEnabled(true);
        base.setCollectionName("test"); base.setStatus("READY"); base.setEmbeddingModelId(7L);
        when(bindings.selectList(any())).thenReturn(List.of(binding));
        when(bases.selectById(1L)).thenReturn(base);
        var provider = new AiModelProvider(); provider.setEnabled(true); provider.setProviderType("TEST");
        when(providers.selectById(10L)).thenReturn(provider);
        for (long id : List.of(7L, 9L)) {
            var model = new AiModel(); model.setEnabled(true); model.setProviderId(10L);
            model.setCapability(id == 7 ? "EMBEDDING" : "CHAT");
            when(models.selectById(id)).thenReturn(model);
        }
        var embedding = mock(EmbeddingProvider.class);
        when(embeddings.get("TEST")).thenReturn(embedding);
        when(embedding.embed(any())).thenReturn(new EmbeddingResult(List.of(List.of(0.5)), 1));
        var client = mock(ChatProvider.class);
        when(chat.get("TEST")).thenReturn(client);
        return client;
    }

    @Test void guidedMissLearnsOnlyTheFinalAnswerWithoutClosingPrompt() {
        var client = setupLearning();
        var conversation = new AiConversation();
        conversation.setAgentId(8L); conversation.setUserId(0L); conversation.setId(99L);
        when(conversations.selectById(99L)).thenReturn(conversation);
        when(client.chat(any())).thenReturn(new ChatResult("""
            {"action":"CHAT","reply":"请携带申请表。"}
            """, null, null));
        try (var tenant = mockStatic(org.dromara.common.tenant.helper.TenantHelper.class);
             var spring = mockStatic(cn.hutool.extra.spring.SpringUtil.class)) {
            tenant.when(org.dromara.common.tenant.helper.TenantHelper::getTenantId).thenReturn("test");
            spring.when(() -> cn.hutool.extra.spring.SpringUtil.getBean(com.fasterxml.jackson.databind.ObjectMapper.class))
                .thenReturn(new com.fasterxml.jackson.databind.ObjectMapper());
            var turn = service.decideGuidedTurn(8L, null, "办理需要什么材料？", null, null, false, List.of(), null, null);
            verifyNoInteractions(learning);
            service.recordGuidedReply(8L, 99L, "请稍后再试。", turn);
            verifyNoInteractions(learning);
            service.recordGuidedReply(8L, 99L, "请携带申请表。还需要帮助吗？", turn);
            verify(learning).captureFallbackAsync(eq("test"), any(), argThat(q -> "办理需要什么材料？".equals(q.getContent())),
                argThat(a -> "请携带申请表。".equals(a.getContent()) && a.getId() != null), isNull(), isNull(), eq("VOICE"));
        }
    }

    @Test void internalPromptsAndModelOnlyCallsDoNotLearn() {
        var client = setupLearning();
        when(client.stream(any(), any())).thenAnswer(call -> {
            call.<java.util.function.Consumer<String>>getArgument(1).accept("答复");
            return new ChatResult("答复", null, null);
        });
        try (var tenant = mockStatic(org.dromara.common.tenant.helper.TenantHelper.class)) {
            tenant.when(org.dromara.common.tenant.helper.TenantHelper::getTenantId).thenReturn("test");
            service.chatOnceModel(8L, null, "请判断意图");
            service.chatOnceInternal(8L, null, "请根据上下文生成建议");
            verifyNoInteractions(learning);
            service.chatOnce(8L, null, "怎么申请？");
            verify(learning).captureFallbackAsync(eq("test"), any(), any(), any(), isNull(), isNull(), eq("VOICE"));
        }
    }

    @Test void noHitDoesNotCallChatEvenWhenAssistantAllowsModelFallback() {
        setup("FALLBACK_MODEL");
        var result = service.chatOnceKnowledgeOnly(8L, null, "未知问题");
        assertEquals("STRICT", result.sourceType()); assertTrue(result.answer().isEmpty());
        assertEquals(false, result.retrieval().get("hit"));
        assertEquals(false, result.retrieval().get("fallback"));
        assertEquals(true, result.retrieval().get("modelFallbackSkipped"));
        verifyNoInteractions(chat, models, learning);
    }
    @Test void strictKnowledgeMissAlsoReturnsWithoutModelGeneration() {
        setup("STRICT");
        assertEquals("STRICT", service.chatOnceKnowledgeOnly(8L, null, "未知问题").sourceType());
        verifyNoInteractions(chat, models, learning);
    }
    @Test void directFaqHitStillAnswersWithoutChat() {
        setup("FALLBACK_MODEL");
        var binding = new AiAgentKnowledgeBase(); binding.setKnowledgeBaseId(1L);
        var base = new AiKnowledgeBase(); base.setId(1L); base.setEnabled(true); base.setCollectionName("test"); base.setStatus("READY");
        var faq = new AiKnowledgeFaq(); faq.setId(2L); faq.setCurrentVersionId(3L); faq.setAnswerMode("DIRECT"); faq.setFaqName("上传指引");
        var version = new AiKnowledgeFaqVersion(); version.setId(3L); version.setNormalizedQuestion("怎么上传"); version.setStandardAnswer("按短信上传。");
        when(bindings.selectList(any())).thenReturn(List.of(binding)); when(bases.selectById(1L)).thenReturn(base);
        stubExactFaq(faq, version);
        var answer = service.chatOnceKnowledgeOnly(8L, null, "怎么上传");
        assertEquals("FAQ_EXACT", answer.sourceType()); assertEquals("按短信上传。", answer.answer());
        verifyNoInteractions(chat, models, learning);
    }

    @Test void guidedProcedureAnswersAnExactDirectFaqWithoutCallingTheModel() {
        setup("FALLBACK_MODEL");
        var binding = new AiAgentKnowledgeBase(); binding.setKnowledgeBaseId(1L);
        var base = new AiKnowledgeBase(); base.setId(1L); base.setEnabled(true); base.setCollectionName("test"); base.setStatus("READY");
        var faq = new AiKnowledgeFaq(); faq.setId(2L); faq.setCurrentVersionId(3L); faq.setAnswerMode("DIRECT"); faq.setFaqName("过户指引");
        var version = new AiKnowledgeFaqVersion(); version.setId(3L); version.setNormalizedQuestion("过户带什么");
        version.setStandardAnswer("请准备供水户号。");
        when(bindings.selectList(any())).thenReturn(List.of(binding)); when(bases.selectById(1L)).thenReturn(base);
        stubExactFaq(faq, version);

        var decision = service.decideGuidedTurn(8L, null, "过户带什么？", null, null, false);

        assertEquals(org.dromara.ai.service.model.GuidedTurnDecision.Action.CHAT, decision.action());
        assertEquals("请准备供水户号。", decision.reply());
        verifyNoInteractions(chat, models, learning);
    }

    @Test void guidedExactFaqAnswersWithoutModelEvenWhenCapabilitiesExist() {
        setup("FALLBACK_MODEL");
        var binding = new AiAgentKnowledgeBase(); binding.setKnowledgeBaseId(1L);
        var base = new AiKnowledgeBase(); base.setId(1L); base.setEnabled(true); base.setCollectionName("test"); base.setStatus("READY");
        var faq = new AiKnowledgeFaq(); faq.setId(2L); faq.setCurrentVersionId(3L); faq.setAnswerMode("DIRECT"); faq.setFaqName("缴费指引");
        var version = new AiKnowledgeFaqVersion(); version.setId(3L); version.setNormalizedQuestion("水费怎么交");
        version.setStandardAnswer("可以在营业厅或线上缴费。");
        when(bindings.selectList(any())).thenReturn(List.of(binding)); when(bases.selectById(1L)).thenReturn(base);
        stubExactFaq(faq, version);
        var capability = new org.dromara.ai.service.model.GuidedTurnDecision.Capability(
            "12", "水费查询", "用户要查询水费、欠费、余额", "", Map.of());

        var turn = service.decideGuidedTurn(8L, null, "水费怎么交？", null, "客户情绪激动时转人工", false,
            List.of(capability), null, null);

        assertEquals(org.dromara.ai.service.model.GuidedTurnDecision.Action.CHAT, turn.decision().action());
        assertEquals("可以在营业厅或线上缴费。", turn.decision().reply());
        verifyNoInteractions(chat, models, learning);
    }

    @Test void guidedExactFaqKeepsConsultationKindWhenAutoCreateIsOn() {
        var agent = setup("FALLBACK_MODEL");
        agent.setGuidedConsultationAutoCreate(true);
        var binding = new AiAgentKnowledgeBase(); binding.setKnowledgeBaseId(1L);
        var base = new AiKnowledgeBase(); base.setId(1L); base.setEnabled(true); base.setCollectionName("test"); base.setStatus("READY");
        var faq = new AiKnowledgeFaq(); faq.setId(2L); faq.setCurrentVersionId(3L); faq.setAnswerMode("DIRECT"); faq.setFaqName("缴费指引");
        var version = new AiKnowledgeFaqVersion(); version.setId(3L); version.setNormalizedQuestion("水费怎么交");
        version.setStandardAnswer("可以在营业厅或线上缴费。");
        when(bindings.selectList(any())).thenReturn(List.of(binding)); when(bases.selectById(1L)).thenReturn(base);
        stubExactFaq(faq, version);

        var turn = service.decideGuidedTurn(8L, null, "水费怎么交？", null, null, false, List.of(), null, null);

        assertEquals("simple", turn.decision().ticketKind());
        assertEquals("可以在营业厅或线上缴费。", turn.decision().reply());
        verifyNoInteractions(chat, models, learning);
    }

    @Test void guidedSemanticDirectFaqAnswersWithoutModelWhenTheHitIsUniqueAndHigh() {
        var client = setupLearning();
        when(faqs.selectList(any())).thenReturn(List.of());
        when(vectors.search(any(), any(), any(), anyInt())).thenAnswer(call -> {
            Map<?, ?> filter = call.getArgument(2);
            if (!"FAQ".equals(String.valueOf(filter.get("sourceType")))) return List.of();
            return List.of(new org.dromara.ai.vector.VectorSearchHit("faq-1", 0.95, Map.of(
                "sourceType", "FAQ", "knowledgeBaseId", 1L, "faqId", 2L, "faqVersionId", 3L,
                "title", "缴费指引", "content", "可以在营业厅或线上缴费。", "answerMode", "DIRECT")));
        });
        try (var tenant = mockStatic(org.dromara.common.tenant.helper.TenantHelper.class)) {
            tenant.when(org.dromara.common.tenant.helper.TenantHelper::getTenantId).thenReturn("test");
            var turn = service.decideGuidedTurn(8L, null, "水费如何缴纳？", null, null, false, List.of(), null, null);
            assertEquals(org.dromara.ai.service.model.GuidedTurnDecision.Action.CHAT, turn.decision().action());
            assertEquals("可以在营业厅或线上缴费。", turn.decision().reply());
            verifyNoInteractions(client, learning);
        }
    }

    @Test void guidedSemanticFaqStaysWithTheModelWhenTheScoreIsOnlyAboveThreshold() {
        var client = setupLearning();
        when(faqs.selectList(any())).thenReturn(List.of());
        when(vectors.search(any(), any(), any(), anyInt())).thenAnswer(call -> {
            Map<?, ?> filter = call.getArgument(2);
            if (!"FAQ".equals(String.valueOf(filter.get("sourceType")))) return List.of();
            return List.of(new org.dromara.ai.vector.VectorSearchHit("faq-1", 0.85, Map.of(
                "sourceType", "FAQ", "knowledgeBaseId", 1L, "faqId", 2L, "faqVersionId", 3L,
                "title", "缴费指引", "content", "可以在营业厅或线上缴费。", "answerMode", "DIRECT")));
        });
        when(client.chat(any())).thenReturn(new ChatResult("""
            {"reply":"可以在营业厅缴费。","action":"CHAT","updates":{},"ticketKind":null}
            """, null, null));
        try (var tenant = mockStatic(org.dromara.common.tenant.helper.TenantHelper.class);
             var spring = mockStatic(cn.hutool.extra.spring.SpringUtil.class)) {
            tenant.when(org.dromara.common.tenant.helper.TenantHelper::getTenantId).thenReturn("test");
            spring.when(() -> cn.hutool.extra.spring.SpringUtil.getBean(com.fasterxml.jackson.databind.ObjectMapper.class))
                .thenReturn(new com.fasterxml.jackson.databind.ObjectMapper());
            var turn = service.decideGuidedTurn(8L, null, "水费如何缴纳？", null, null, false, List.of(), null, null);
            assertEquals("可以在营业厅缴费。", turn.decision().reply());
            verify(client).chat(any());
        }
    }

    @Test void guidedKnowledgeTurnSpeaksTheReplyBeforeTheFullDecisionArrives() {
        var client = setupLearning();
        when(faqs.selectList(any())).thenReturn(List.of());
        when(client.stream(any(), any())).thenAnswer(call -> {
            var delta = call.<java.util.function.Consumer<String>>getArgument(1);
            delta.accept("{\"reply\":\"请携带申请表。\",");
            delta.accept("\"action\":\"CHAT\",\"updates\":{},\"ticketKind\":null}");
            return new ChatResult("{\"reply\":\"请携带申请表。\",\"action\":\"CHAT\",\"updates\":{},\"ticketKind\":null}", null, null);
        });
        var early = new java.util.concurrent.atomic.AtomicReference<String>();
        try (var tenant = mockStatic(org.dromara.common.tenant.helper.TenantHelper.class);
             var spring = mockStatic(cn.hutool.extra.spring.SpringUtil.class)) {
            tenant.when(org.dromara.common.tenant.helper.TenantHelper::getTenantId).thenReturn("test");
            spring.when(() -> cn.hutool.extra.spring.SpringUtil.getBean(com.fasterxml.jackson.databind.ObjectMapper.class))
                .thenReturn(new com.fasterxml.jackson.databind.ObjectMapper());
            var turn = service.decideGuidedTurn(8L, null, "办理需要什么材料？", null, null, false, List.of(), null, null, early::set);
            assertEquals("请携带申请表。", early.get());
            assertEquals("请携带申请表。", turn.decision().reply());
            verify(client).stream(any(), any());
            verify(client, never()).chat(any());
        }
    }

    @Test void guidedLiveQueryAsksTheUniqueConfiguredCapabilityWithoutModel() {
        setup("FALLBACK_MODEL");
        var capability = new org.dromara.ai.service.model.GuidedTurnDecision.Capability(
            "12", "水费查询", "用户要查询水费、欠费、余额", "", Map.of());

        var turn = service.decideGuidedTurn(8L, null, "帮我查一下水费", null, null, false,
            List.of(capability), null, null);

        assertEquals(org.dromara.ai.service.model.GuidedTurnDecision.Action.ASK_CAPABILITY_CONFIRMATION, turn.decision().action());
        assertEquals("12", turn.decision().capabilityId());
        assertEquals("帮我查一下水费", turn.decision().capabilityRequestQuote());
        verifyNoInteractions(chat, models, learning, bindings);
    }

    @Test void previewAfterIntentChangeUsesCurrentUtteranceAndDoesNotPersistConversation() {
        var agent = setup("STRICT");
        agent.setChatModelId(9L);
        agent.setSystemPrompt("回答要简短。");
        agent.setGuidedBusinessPrompt("仅在必要时询问一项信息。");
        var model = new AiModel();
        model.setEnabled(true);
        model.setCapability("CHAT");
        model.setProviderId(10L);
        var provider = new AiModelProvider();
        provider.setEnabled(true);
        provider.setProviderType("PREVIEW");
        var client = mock(ChatProvider.class);
        when(models.selectById(9L)).thenReturn(model);
        when(providers.selectById(10L)).thenReturn(provider);
        when(chat.get("PREVIEW")).thenReturn(client);
        when(client.chat(any())).thenReturn(new ChatResult("您想反映什么情况？", null, null));

        var result = service.previewMainDialogue(8L, "不办理了，我要反映服务问题",
            List.of(new HistoryTurn("我想办理", "请提供办理地点。")), PreviewMode.CHANGED_INTENT);

        assertEquals("您想反映什么情况？", result.answer());
        assertNull(result.conversationId());
        var request = org.mockito.ArgumentCaptor.forClass(ChatRequest.class);
        verify(client).chat(request.capture());
        assertTrue(request.getValue().messages().get(0).content().contains("不再追问旧业务"));
        assertTrue(request.getValue().messages().get(0).content().contains("回答要简短"));
        assertEquals(new ChatMessage("assistant", "请提供办理地点。"), request.getValue().messages().get(2));
        assertEquals(new ChatMessage("user", "不办理了，我要反映服务问题"), request.getValue().messages().get(3));
        verifyNoInteractions(conversations, messages, learning);
    }
}
