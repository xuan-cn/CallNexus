package org.dromara.ai.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;

import cn.hutool.extra.spring.SpringUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.dromara.ai.domain.*;
import org.dromara.ai.mapper.*;
import org.dromara.ai.provider.ChatProvider;
import org.dromara.ai.provider.ChatProviderRegistry;
import org.dromara.ai.provider.ChatResult;
import org.dromara.ai.service.AiTicketBusinessContextProvider;
import org.dromara.ai.service.AiAgentAssistStreamService;
import org.dromara.ai.service.AiTicketSampleClassificationService;
import org.dromara.ai.service.GuidedVoiceDraftService;
import org.dromara.ai.service.model.AiTicketTemplateContext;
import org.dromara.ai.service.model.AiTicketTemplateContext.Field;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import java.time.LocalDateTime;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
@ExtendWith(MockitoExtension.class)
class GuidedTicketAnalysisTest {
    @BeforeAll
    static void initDraftMetadata() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "guided-analysis"), AiTicketDraft.class);
    }

    private final ObjectMapper json = new ObjectMapper();
    private final AiTicketTemplateContext template = new AiTicketTemplateContext(null, "", "登记", List.of(
        new Field("place", "地点", "INPUT", true, null, List.of()),
        new Field("name", "姓名", "INPUT", false, null, List.of()),
        new Field("phone", "联系电话", "INPUT", true, null, List.of()),
        new Field("body", "问题描述", "TEXTAREA", true, null, List.of()),
        new Field("category", "类别", "SELECT", false, null, List.of("A", "B")),
        new Field("topic", "主题", "SELECT", false, null, List.of("x"), Map.of(), "category", Map.of("x", List.of("A")))));
    private static final String OUTPUT = """
        {"title":"设施故障","summary":"客户要求检查设施。","ticketKind":"formal","requiresReview":false,
         "formData":{"place":"东街","name":"张三","phone":"123456","category":"B","topic":"x","unknown":"x"}}
        """;
    @Mock AiTicketDraftMapper drafts;
    @Mock AiTicketDraftAuditMapper audits;
    @Mock AiAgentAssistStreamService stream;
    @Mock AiRealtimeCallSessionMapper sessions;
    @Mock AiAgentMapper agents;
    @Mock AiModelMapper models;
    @Mock AiModelProviderMapper providers;
    @Mock AiCallTranscriptMapper transcripts;
    @Mock AiCallTranscriptSegmentMapper segments;
    @Mock ObjectProvider<AiTicketBusinessContextProvider> contexts;
    @Mock AiTicketBusinessContextProvider context;
    @Mock AiTicketSampleClassificationService samples;
    @Mock ChatProviderRegistry registry;
    @Mock ChatProvider chat;
    @Mock GuidedVoiceDraftService guided;
    @InjectMocks AiTicketDraftGenerator generator;

    @Test
    void onlyFillsSupportedFieldsAndKeepsConfirmedValues() throws Exception {
        var result = GuidedTicketAnalysis.merge(json.readTree(OUTPUT), template, Map.of("place", "西街"),
            "formal", List.of("东街，张三，123456"));
        assertEquals(Map.of("place","西街", "name","张三", "category","B"), result.fields());
        assertNull(result.review());
        var conflict = GuidedTicketAnalysis.merge(json.readTree(OUTPUT), template, Map.of(), "simple", List.of("东街"));
        assertEquals("simple", conflict.kind());
        assertNotNull(conflict.review());
        assertFalse(conflict.fields().containsKey("name"));
        assertThrows(IllegalArgumentException.class, () -> GuidedTicketAnalysis.merge(json.readTree("{}"),
            template, Map.of(), null, List.of()));
    }

    @Test
    void descriptionSyncPreservesIndependentText() {
        var form = new LinkedHashMap<String, Object>();
        form.put("body", "原摘要");
        GuidedTicketAnalysis.syncDescription(template, form, "原摘要\n\n已确认", "整理摘要");
        assertEquals("整理摘要", form.get("body"));
        GuidedTicketAnalysis.syncDescription(template, form, "原摘要", "新的内容");
        assertEquals("整理摘要", form.get("body"));
    }

    private AiTicketDraftTask task() {
        var task = new AiTicketDraftTask();
        task.setAiAgentId(1L);
        task.setBusinessCallId("call");
        task.setTriggerType(GuidedVoiceDraftService.CONFIRMED_RETAIN);
        task.setCreateTime(new Date());
        var draft = new AiTicketDraft();
        draft.setId(10L);
        draft.setTicketTemplateId(9L);
        draft.setTicketKind("formal");
        draft.setStatus("PENDING_REVIEW");
        draft.setVersion(0);
        draft.setTitle("原始标题");
        draft.setFormDataJson("{}");
        when(drafts.selectOne(any())).thenReturn(draft);
        return task;
    }

    @Test
    void onlyConfiguredAgentsDeferCreationAndQueueOneTask() {
        try (var spring = mockStatic(SpringUtil.class)) {
            spring.when(() -> SpringUtil.getBean(ObjectMapper.class)).thenReturn(json);
            var tasks = mock(AiTicketDraftTaskMapper.class);
            var events = mock(org.springframework.context.ApplicationEventPublisher.class);
            var service = new GuidedVoiceDraftService(null, drafts, audits, contexts, tasks, samples, agents, null, events);
            when(contexts.getIfAvailable()).thenReturn(context);
            var agent = new AiAgent();
            agent.setTicketAnalysisModelId(32L);
            when(agents.selectById(1L)).thenReturn(agent);
            var intake = new org.dromara.ai.service.model.GuidedIntake(template);
            intake.collect(Map.of("place", "东街"), false, "标题", "说明");
            var setup = new GuidedVoiceDraftService.Setup(9L, null, intake);
            var pending = service.retain(setup, "call", 1L, true);
            assertTrue(pending.isAnalysisPending());
            assertNull(service.attemptConfirmedAutoCreation(pending));
            verify(tasks).insert(argThat((AiTicketDraftTask t) -> "WAITING".equals(t.getStatus())
                && GuidedVoiceDraftService.CONFIRMED_RETAIN.equals(t.getTriggerType())));
            agent.setTicketAnalysisModelId(null);
            assertFalse(service.retainOnHangup(setup, "other", 1L).isAnalysisPending());
            verify(events, times(2)).publishEvent(any(org.dromara.ai.event.AiTicketDraftReadyNoticeEvent.class));
            verifyNoMoreInteractions(tasks);
        }
    }

    @Test
    void completedAnalysisUsesOriginalCreationRouteAndSkipsRepeat() {
        var task = task();
        when(contexts.getObject()).thenReturn(context);
        when(context.load(9L, null)).thenReturn(template);
        when(drafts.update(isNull(), any())).thenReturn(1);
        var stored = new AiTicketDraft();
        stored.setId(10L);
        stored.setStatus("PENDING_REVIEW");
        stored.setVersion(1);
        when(drafts.selectById(10L)).thenReturn(stored);
        var result = new GuidedTicketAnalysis.Result("标题", "说明", "formal", Map.of("place", "东街"), null);
        try (var spring = mockStatic(SpringUtil.class)) {
            spring.when(() -> SpringUtil.getBean(ObjectMapper.class)).thenReturn(json);
            generator.applyGuidedAnalysis(task, result);
            when(drafts.selectOne(any())).thenReturn(stored);
            assertThrows(AiTicketDraftGenerator.SkipGenerationException.class, () -> generator.applyGuidedAnalysis(task, result));
            verify(guided).attemptConfirmedAutoCreation(any());
            verifyNoMoreInteractions(guided);
        }
    }

    @Test
    void ongoingCallWaitsInsteadOfInvokingModel() {
        var task = task();
        when(sessions.selectOne(any())).thenReturn(new AiRealtimeCallSession());
        assertNull(generator.prepareGuidedAnalysis(task));
        verifyNoInteractions(chat, models, guided);
    }

    @Test
    void manualChangeWinsDuringAnalysis() {
        var task = task();
        when(contexts.getObject()).thenReturn(context);
        when(context.load(9L, null)).thenReturn(template);
        var result = new GuidedTicketAnalysis.Result("标题", "内容", "formal", Map.of(), null);
        try (var spring = mockStatic(SpringUtil.class)) {
            spring.when(() -> SpringUtil.getBean(ObjectMapper.class)).thenReturn(json);
            assertThrows(AiTicketDraftGenerator.SkipGenerationException.class, () -> generator.applyGuidedAnalysis(task, result));
            verify(drafts).update(isNull(), any());
            verifyNoInteractions(guided);
        }
    }

    @Test
    void usesDedicatedModelAfterHangupAndRetainsSourceOnInvalidJson() {
        var task = task();
        var session = new AiRealtimeCallSession();
        session.setAiAgentId(1L);
        session.setEndedAt(LocalDateTime.now());
        when(sessions.selectOne(any())).thenReturn(session);
        var agent = new AiAgent();
        agent.setEnabled(true);
        agent.setGuidedServiceEnabled(true);
        agent.setChatModelId(8L);
        agent.setTicketAnalysisModelId(32L);
        when(agents.selectById(1L)).thenReturn(agent);
        when(contexts.getObject()).thenReturn(context);
        when(context.load(9L, null)).thenReturn(template);
        var transcript = new AiCallTranscript();
        transcript.setId(77L);
        when(transcripts.selectOne(any())).thenReturn(transcript);
        var line = new AiCallTranscriptSegment();
        line.setSpeaker("CUSTOMER");
        line.setTextContent("东街");
        when(segments.selectList(any())).thenReturn(List.of(line));
        var model = new AiModel();
        model.setEnabled(true);
        model.setCapability("CHAT");
        model.setProviderId(4L);
        when(models.selectById(32L)).thenReturn(model);
        var provider = new AiModelProvider();
        provider.setEnabled(true);
        provider.setProviderType("TEST");
        when(providers.selectById(4L)).thenReturn(provider);
        when(registry.get("TEST")).thenReturn(chat);
        when(chat.chat(any())).thenReturn(new ChatResult(OUTPUT, 1, 1), new ChatResult("invalid", 1, 1));
        try (var spring = mockStatic(SpringUtil.class)) {
            spring.when(() -> SpringUtil.getBean(ObjectMapper.class)).thenReturn(json);
            var result = generator.prepareGuidedAnalysis(task);
            assertEquals("东街", result.fields().get("place"));
            var invalid = generator.prepareGuidedAnalysis(task);
            assertEquals("原始标题", invalid.title());
            assertNotNull(invalid.review());
            verify(models, never()).selectById(8L);
            verifyNoInteractions(guided);
        }
    }
}
