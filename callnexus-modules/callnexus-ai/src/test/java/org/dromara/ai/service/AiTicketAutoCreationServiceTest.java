package org.dromara.ai.service;

import cn.hutool.extra.spring.SpringUtil;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.ai.domain.AiTicketDraft;
import org.dromara.ai.domain.AiTicketPolicy;
import org.dromara.ai.mapper.AiTicketDraftAuditMapper;
import org.dromara.ai.mapper.AiTicketDraftMapper;
import org.dromara.ai.service.impl.AiTicketAutoCreationService;
import org.dromara.common.json.utils.JsonUtils;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@Tag("dev")
class AiTicketAutoCreationServiceTest {

    private AiTicketDraftMapper draftMapper;
    private AiTicketDraftAuditMapper auditMapper;
    private AiTicketConversionService conversion;
    private AiTicketAutoCreationService service;

    @BeforeAll
    static void initializeJsonMapper() {
        var builder = new MapperBuilderAssistant(new MybatisConfiguration(), "ai-ticket-auto-test");
        builder.setCurrentNamespace(AiTicketDraftMapper.class.getName());
        TableInfoHelper.initTableInfo(builder, AiTicketDraft.class);
        try (var spring = mockStatic(SpringUtil.class)) {
            spring.when(() -> SpringUtil.getBean(ObjectMapper.class)).thenReturn(new ObjectMapper().findAndRegisterModules());
            JsonUtils.getObjectMapper();
        }
    }

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        draftMapper = mock(AiTicketDraftMapper.class);
        conversion = mock(AiTicketConversionService.class);
        ObjectProvider<AiTicketConversionService> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(conversion);
        when(draftMapper.update(any(), any())).thenReturn(1);
        auditMapper = mock(AiTicketDraftAuditMapper.class);
        service = new AiTicketAutoCreationService(draftMapper, auditMapper, provider);
    }

    @Test
    void shouldCreateTicketWhenAllSafetyGatesPass() {
        AiTicketDraft draft = draft(new BigDecimal("0.92"), "[]");
        AiTicketPolicy policy = policy("ALLOW");
        policy.setDefaultSkillGroupId(8L);
        policy.setAfterCreateAction("RESOLVE");
        when(conversion.convert(any())).thenReturn(99L);
        when(draftMapper.selectById(10L)).thenReturn(draft);

        service.attempt(policy, draft);

        ArgumentCaptor<AiTicketConversionService.Command> captor = ArgumentCaptor.forClass(AiTicketConversionService.Command.class);
        verify(conversion).convert(captor.capture());
        assertThat(captor.getValue().conversionMode()).isEqualTo("AUTO");
        assertThat(captor.getValue().defaultSkillGroupId()).isEqualTo(8L);
        assertThat(captor.getValue().afterCreateAction()).isEqualTo("RESOLVE");
        assertThat(captor.getValue().customerTemplateId()).isEqualTo(21L);
    }

    @Test
    void shouldDowngradeWhenConfidenceOrRequiredFieldsFail() {
        AiTicketDraft draft = draft(new BigDecimal("0.65"), "[\"issueType\"]");
        when(draftMapper.selectById(10L)).thenReturn(draft);

        service.attempt(policy("ALLOW"), draft);

        verify(conversion, never()).convert(any());
        verify(conversion, never()).findDuplicateTicket(any(), any(), any(), any());
        verify(draftMapper).update(isNull(), any());
    }

    @Test
    void shouldDowngradeWhenDuplicateExistsInsideWindow() {
        AiTicketDraft draft = draft(new BigDecimal("0.95"), "[]");
        when(conversion.findDuplicateTicket(null, "19029157428", 20L, 24)).thenReturn(88L);
        when(draftMapper.selectById(10L)).thenReturn(draft);

        service.attempt(policy("SKIP"), draft);

        verify(conversion, never()).convert(any());
        verify(conversion).findDuplicateTicket(null, "19029157428", 20L, 24);
    }

    @Test
    void guidedSimplePreservesKindAndOnlyCreatesLocally() {
        AiTicketPolicy policy = guided("simple", "[]", true);
        policy.setAfterCreateAction("SUBMIT");
        when(conversion.convert(any())).thenReturn(99L);
        assertThat(service.attemptGuided(policy, 10L, "AUTO_SIMPLE")).isEqualTo(99L);
        var captor = ArgumentCaptor.forClass(AiTicketConversionService.Command.class);
        verify(conversion).convert(captor.capture());
        assertThat(captor.getValue().ticketKind()).isEqualTo("simple");
        assertThat(captor.getValue().conversionMode()).isEqualTo("GUIDED_AUTO");
        assertThat(captor.getValue().afterCreateAction()).isEqualTo("CREATE_ONLY");
    }

    @Test
    void guidedFormalOnlyCreatesWhenExplicitlyEnabled() {
        AiTicketPolicy policy = guided("formal", "[]", true);
        assertThat(service.attemptGuided(policy, 10L, "DRAFT_REVIEW")).isNull();
        assertThat(service.attemptGuided(policy, 10L, "AUTO_SIMPLE")).isNull();
        verifyNoInteractions(conversion);
        when(conversion.convert(any())).thenReturn(99L);
        assertThat(service.attemptGuided(policy, 10L, "AUTO_FORMAL_SIMPLE")).isEqualTo(99L);
        verify(conversion).convert(argThat(command -> "formal".equals(command.ticketKind())));
    }

    @Test
    void guidedHangupCreatesWhenFieldsAreCompleteWithoutUsingConfirmationAudit() {
        var policy = guided("formal", "[]", true);
        policy.setAfterCreateAction("SUBMIT");
        when(conversion.convert(any())).thenReturn(99L);
        assertThat(service.attemptGuidedOnHangup(policy, 10L, "AUTO_FORMAL_SIMPLE")).isEqualTo(99L);
        verify(conversion).convert(argThat(command -> "formal".equals(command.ticketKind())
            && "CREATE_ONLY".equals(command.afterCreateAction())));
    }

    @Test
    void guidedHangupKeepsIncompleteDraftsAndRespectsSelectedTicketKinds() {
        assertThat(service.attemptGuidedOnHangup(guided("formal", "[]", true), 10L, "AUTO_SIMPLE")).isNull();
        assertThat(service.attemptGuidedOnHangup(guided("formal", "[\"content\"]", true), 10L, "AUTO_FORMAL_SIMPLE")).isNull();
        assertThat(service.attemptGuidedOnHangup(guided("simple", "[]", false), 10L, "AUTO_SIMPLE")).isNull();
        verify(conversion, never()).convert(any());
    }

    @Test
    void consultationCreatesOnlySimpleLocalTicketsWithoutCheckingCrossCallDuplicates() {
        var policy = guided("simple", "[]", true);
        policy.setAfterCreateAction("SUBMIT");
        when(conversion.convert(any())).thenReturn(99L);
        assertThat(service.attemptConsultation(policy, 10L)).isEqualTo(99L);
        verify(conversion).convert(argThat(command -> "simple".equals(command.ticketKind())
            && "CREATE_ONLY".equals(command.afterCreateAction())));
        verify(conversion, never()).findDuplicateTicket(any(), any(), any(), any());
    }

    @Test
    void consultationDoesNotCreateWithoutAuditOrRequiredFields() {
        assertThat(service.attemptConsultation(guided("simple", "[]", false), 10L)).isNull();
        assertThat(service.attemptConsultation(guided("simple", "[\"content\"]", true), 10L)).isNull();
        assertThat(service.attemptConsultation(guided("formal", "[]", true), 10L)).isNull();
        verify(conversion, never()).convert(any());
    }

    @Test
    void guidedSkipsUnconfirmedUnknownIncompleteAndDuplicateDrafts() {
        assertThat(service.attemptGuided(guided("simple", "[]", false), 10L, "AUTO_SIMPLE")).isNull();
        assertThat(service.attemptGuided(guided(null, "[]", true), 10L, "AUTO_FORMAL_SIMPLE")).isNull();
        assertThat(service.attemptGuided(guided("formal", "[\"topic\"]", true), 10L, "AUTO_FORMAL_SIMPLE")).isNull();
        var policy = guided("formal", "[]", true);
        when(conversion.findDuplicateTicket(null, "19029157428", 20L, 24)).thenReturn(88L);
        assertThat(service.attemptGuided(policy, 10L, "AUTO_FORMAL_SIMPLE")).isNull();
        verify(conversion, never()).convert(any());
    }

    private AiTicketPolicy guided(String kind, String missingFields, boolean confirmed) {
        var draft = draft(BigDecimal.ONE, missingFields);
        draft.setPolicyId(-1L);
        draft.setTicketKind(kind);
        when(draftMapper.selectOne(any())).thenReturn(draft);
        when(draftMapper.selectById(10L)).thenReturn(draft);
        when(auditMapper.exists(any())).thenReturn(confirmed);
        when(conversion.findDuplicateTicket(null, "19029157428", 20L, 24)).thenReturn(null);
        var policy = policy("ALLOW");
        policy.setAiAgentId(2L);
        policy.setTicketTemplateId(20L);
        return policy;
    }

    private AiTicketPolicy policy(String duplicatePolicy) {
        AiTicketPolicy policy = new AiTicketPolicy();
        policy.setCreationMode("AUTO_CREATE");
        policy.setConfidenceThreshold(new BigDecimal("0.8"));
        policy.setCustomerTemplateId(21L);
        policy.setDuplicatePolicy(duplicatePolicy);
        policy.setDuplicateWindowHours(24);
        policy.setAfterCreateAction("CREATE_ONLY");
        return policy;
    }

    private AiTicketDraft draft(BigDecimal confidence, String missingFields) {
        AiTicketDraft draft = new AiTicketDraft();
        draft.setId(10L);
        draft.setAiAgentId(2L);
        draft.setSourceCallId("call-1");
        draft.setCallerNumber("19029157428");
        draft.setTicketTemplateId(20L);
        draft.setStatus(confidence.compareTo(new BigDecimal("0.8")) < 0 ? "LOW_CONFIDENCE" : "PENDING_REVIEW");
        draft.setConfidence(confidence);
        draft.setMissingFieldsJson(missingFields);
        draft.setFormDataJson("{}");
        return draft;
    }
}
