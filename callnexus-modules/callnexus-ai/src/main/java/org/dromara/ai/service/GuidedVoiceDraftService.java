package org.dromara.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.ai.domain.AiTicketDraft;
import org.dromara.ai.domain.AiTicketDraftAudit;
import org.dromara.ai.domain.AiTicketDraftTask;
import org.dromara.ai.domain.AiTicketPolicy;
import org.dromara.ai.domain.response.AiTicketDraftResponse;
import org.dromara.ai.mapper.AiTicketDraftAuditMapper;
import org.dromara.ai.mapper.AiTicketDraftMapper;
import org.dromara.ai.mapper.AiTicketDraftTaskMapper;
import org.dromara.ai.mapper.AiTicketPolicyMapper;
import org.dromara.ai.mapper.AiAgentMapper;
import org.dromara.ai.event.AiTicketDraftReadyNoticeEvent;
import org.dromara.ai.service.impl.AiTicketAutoCreationService;
import org.dromara.ai.service.model.GuidedIntake;
import org.dromara.ai.service.model.GuidedTurnDecision;
import org.dromara.common.json.utils.JsonUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;

@Service
@RequiredArgsConstructor
@Slf4j
public class GuidedVoiceDraftService {
    public static final String CONFIRMED_RETAIN = "GUIDED_CONFIRMED_RETAIN";
    public static final String REVIEW_RETAIN = "GUIDED_RETAIN";

    public static boolean analysisTrigger(String trigger) {
        return REVIEW_RETAIN.equals(trigger) || CONFIRMED_RETAIN.equals(trigger) || AiTicketAutoCreationService.HANGUP_RETAIN.equals(trigger)
            || AiTicketAutoCreationService.CONSULTATION_RETAIN.equals(trigger);
    }

    private final AiTicketPolicyMapper policies;
    private final AiTicketDraftMapper drafts;
    private final AiTicketDraftAuditMapper audits;
    private final ObjectProvider<AiTicketBusinessContextProvider> providers;
    private final AiTicketDraftTaskMapper tasks;
    private final AiTicketSampleClassificationService classification;
    private final AiAgentMapper agents;
    private final AiTicketAutoCreationService autoCreation;
    private final ApplicationEventPublisher eventPublisher;

    public Setup load(Long agentId, String callerNumber) {
        return load(agentId, callerNumber, true);
    }

    public Setup load(Long agentId, String callerNumber, boolean inbound) {
        return load(agentId, callerNumber, inbound, null);
    }

    public Setup load(Long agentId, String callerNumber, boolean inbound, Long templateOverride) {
        var provider = providers.getIfAvailable();
        if (provider == null) return null;
        var policy = policies.selectOne(new LambdaQueryWrapper<AiTicketPolicy>()
            .eq(AiTicketPolicy::getAiAgentId, agentId).eq(AiTicketPolicy::getEnabled, true).last("LIMIT 1"));
        if (policy == null) return null;
        Long templateId = templateOverride != null && templateOverride > 0 ? templateOverride : policy.getTicketTemplateId();
        if (templateId == null) return null;
        var template = provider.load(templateId, callerNumber);
        var fields = classification.fields(provider, templateId, template);
        return new Setup(templateId, callerNumber, new GuidedIntake(template,
            fields == null ? Set.of() : Set.of(fields.categoryField(), fields.topicField()), inbound ? callerNumber : null));
    }

    @Transactional(rollbackFor = Exception.class)
    public AiTicketDraftResponse retain(Setup setup, String callId, Long agentId, boolean confirmed) {
        return retain(setup, callId, agentId, confirmed ? CONFIRMED_RETAIN : REVIEW_RETAIN);
    }

    @Transactional(rollbackFor = Exception.class)
    public AiTicketDraftResponse retainOnHangup(Setup setup, String callId, Long agentId) {
        return retain(setup, callId, agentId, AiTicketAutoCreationService.HANGUP_RETAIN);
    }

    @Transactional(rollbackFor = Exception.class)
    public AiTicketDraftResponse retainConsultation(Setup setup, String callId, Long agentId, GuidedTurnDecision decision,
                                                     boolean sameTemplate) {
        var intake = setup.intake();
        if (intake.saved() || intake.active() || drafts.exists(new LambdaQueryWrapper<AiTicketDraft>()
            .eq(AiTicketDraft::getSourceCallId, callId).eq(AiTicketDraft::getPolicyId, GuidedIntake.DRAFT_POLICY_ID))) return null;
        var values = new java.util.LinkedHashMap<String, Object>();
        if (sameTemplate && decision.updates() != null) values.putAll(decision.updates());
        String summary = consultationSummary(decision);
        String title = consultationTitle(decision);
        for (var field : intake.collectionFields()) {
            if (field.defaultValue() instanceof String defaultValue && field.options() != null && field.options().contains(defaultValue)) {
                values.putIfAbsent(field.code(), defaultValue);
            }
            if ("TEXTAREA".equals(field.type()) && Set.of("工单内容", "咨询内容", "问题描述", "咨询摘要").contains(field.name())) {
                values.put(field.code(), summary);
            }
        }
        intake.collect(values, false, title, summary);
        intake.summarizeTicketKind("simple");
        return retain(setup, callId, agentId, AiTicketAutoCreationService.CONSULTATION_RETAIN);
    }

    private static String consultationSummary(GuidedTurnDecision decision) {
        if (decision.ticketSummary() != null && !decision.ticketSummary().isBlank()) return decision.ticketSummary();
        return decision.reply() == null ? "" : decision.reply().strip();
    }

    private static String consultationTitle(GuidedTurnDecision decision) {
        if (decision.ticketTitle() != null && !decision.ticketTitle().isBlank()) return decision.ticketTitle();
        String reply = consultationSummary(decision);
        return reply.length() <= 40 ? reply : reply.substring(0, 40);
    }

    private AiTicketDraftResponse retain(Setup setup, String callId, Long agentId, String auditAction) {
        var intake = setup.intake();
        if (!intake.active() || intake.saved() || !intake.hasDraftContent()) return null;
        var provider = providers.getIfAvailable();
        if (provider == null || provider.hasFormalTicket(callId)) return null;
        var draft = new AiTicketDraft();
        draft.setPolicyId(GuidedIntake.DRAFT_POLICY_ID);
        draft.setAiAgentId(agentId);
        draft.setSourceCallId(callId);
        draft.setCustomerId(intake.template().customerId());
        draft.setCallerNumber(setup.callerNumber());
        draft.setTicketTemplateId(setup.templateId());
        draft.setStatus("PENDING_REVIEW");
        draft.setTitle(intake.draftTitle());
        String summary = intake.draftSummary();
        String reviewNote = switch (auditAction) {
            case CONFIRMED_RETAIN -> "客户已确认本次采集内容。";
            case AiTicketAutoCreationService.HANGUP_RETAIN -> "通话结束，已保留采集内容，客户未单独确认。";
            case AiTicketAutoCreationService.CONSULTATION_RETAIN -> "普通咨询自动留痕，不涉及客户确认或派单。";
            default -> "客户未完成确认，已保留采集信息，请人工补核。";
        };
        draft.setSummary(summary.isBlank() ? reviewNote : summary + "\n\n" + reviewNote);
        draft.setTicketKind(intake.ticketKind());
        draft.setFormDataJson(JsonUtils.toJsonString(intake.values()));
        draft.setMissingFieldsJson(JsonUtils.toJsonString(intake.reviewMissing()));
        draft.setEvidenceJson("[]");
        draft.setVersion(0);
        drafts.insert(draft);
        eventPublisher.publishEvent(new AiTicketDraftReadyNoticeEvent(
            draft.getId(),
            draft.getTitle(),
            draft.getCallerNumber(),
            draft.getStatus(),
            draft.getVersion(),
            draft.getSourceCallId()
        ));
        var agent = analysisTrigger(auditAction) ? agents.selectById(agentId) : null;
        boolean analyze = agent != null && agent.getTicketAnalysisModelId() != null;
        if (analyze || intake.hasInferredFields()) {
            var task = new AiTicketDraftTask();
            task.setPolicyId(GuidedIntake.DRAFT_POLICY_ID);
            task.setAiAgentId(agentId);
            task.setBusinessCallId(callId);
            // 同一通话只创建一个任务，分析完成后再做样本分类，避免并发修改草稿。
            task.setTriggerType(analyze ? auditAction : AiTicketSampleClassificationService.TASK_TYPE);
            task.setStatus(analyze ? "WAITING" : "READY");
            if (analyze) task.setNextRetryAt(java.time.LocalDateTime.now().plusSeconds(3));
            task.setCallCompleted(false);
            task.setTranscriptReady(false);
            task.setRetryCount(0);
            task.setVersion(0);
            tasks.insert(task);
        }
        var audit = new AiTicketDraftAudit();
        audit.setDraftId(draft.getId());
        audit.setActionType(auditAction);
        audit.setAfterDataJson(JsonUtils.toJsonString(draft));
        audit.setRemark(reviewNote);
        audits.insert(audit);
        var view = new AiTicketDraftResponse();
        view.setId(draft.getId());
        view.setAiAgentId(agentId);
        view.setSourceCallId(callId);
        view.setCustomerId(draft.getCustomerId());
        view.setCallerNumber(setup.callerNumber());
        view.setTicketTemplateId(setup.templateId());
        view.setStatus(draft.getStatus());
        view.setTitle(draft.getTitle());
        view.setSummary(draft.getSummary());
        view.setTicketKind(draft.getTicketKind());
        view.setFormData(intake.values());
        view.setMissingFields(intake.reviewMissing());
        view.setEvidence(java.util.List.of());
        view.setVersion(0);
        view.setGuidedDraft(true);
        view.setAnalysisPending(analyze);
        return view;
    }

    public Long attemptConfirmedAutoCreation(AiTicketDraftResponse draft) {
        return attemptAutoCreation(draft, false, false);
    }

    public Long attemptHangupAutoCreation(AiTicketDraftResponse draft) {
        return attemptAutoCreation(draft, false, true);
    }

    public Long attemptConsultationAutoCreation(AiTicketDraftResponse draft) {
        return attemptAutoCreation(draft, true, false);
    }

    private Long attemptAutoCreation(AiTicketDraftResponse draft, boolean consultation, boolean hangup) {
        if (draft.isAnalysisPending()) return null;
        try {
            var agent = agents.selectById(draft.getAiAgentId());
            if (agent == null || !Boolean.TRUE.equals(agent.getEnabled()) || !Boolean.TRUE.equals(agent.getGuidedServiceEnabled())) return null;
            if (consultation && !Boolean.TRUE.equals(agent.getGuidedConsultationAutoCreate())) return null;
            var policy = policies.selectOne(new LambdaQueryWrapper<AiTicketPolicy>()
                .eq(AiTicketPolicy::getAiAgentId, draft.getAiAgentId()).eq(AiTicketPolicy::getEnabled, true).last("LIMIT 1"));
            if (policy == null) return null;
            var configuredTemplate = agent.getGuidedConsultationTemplateId();
            if (consultation && configuredTemplate != null && configuredTemplate > 0) {
                policy.setTicketTemplateId(configuredTemplate);
            }
            if (!draft.getTicketTemplateId().equals(policy.getTicketTemplateId())) return null;
            String mode = agent.getGuidedTicketCreationMode();
            // 普通咨询留单也受「对话办事建单方式」约束：全部人工审核时只保留草稿，不直接建简易工单
            if (consultation) {
                if (!"AUTO_SIMPLE".equals(mode) && !"AUTO_FORMAL_SIMPLE".equals(mode)) return null;
                return autoCreation.attemptConsultation(policy, draft.getId());
            }
            return hangup ? autoCreation.attemptGuidedOnHangup(policy, draft.getId(), mode)
                : autoCreation.attemptGuided(policy, draft.getId(), mode);
        } catch (RuntimeException exception) {
            log.warn("对话办事自动建单失败，保留待审草稿，draftId={}，errorType={}", draft.getId(), exception.getClass().getSimpleName());
            return null;
        }
    }

    public record Setup(Long templateId, String callerNumber, GuidedIntake intake) { }
}
