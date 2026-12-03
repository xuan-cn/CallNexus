package org.dromara.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.dromara.ai.domain.AiTicketDraft;
import org.dromara.ai.domain.AiTicketDraftAudit;
import org.dromara.ai.domain.AiTicketDraftTask;
import org.dromara.ai.domain.AiTicketPolicy;
import org.dromara.ai.domain.response.AiTicketDraftResponse;
import org.dromara.ai.mapper.AiTicketDraftAuditMapper;
import org.dromara.ai.mapper.AiTicketDraftMapper;
import org.dromara.ai.mapper.AiTicketDraftTaskMapper;
import org.dromara.ai.mapper.AiTicketPolicyMapper;
import org.dromara.ai.service.model.GuidedIntake;
import org.dromara.common.json.utils.JsonUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;

@Service
@RequiredArgsConstructor
public class GuidedVoiceDraftService {
    private final AiTicketPolicyMapper policies;
    private final AiTicketDraftMapper drafts;
    private final AiTicketDraftAuditMapper audits;
    private final ObjectProvider<AiTicketBusinessContextProvider> providers;
    private final AiTicketDraftTaskMapper tasks;
    private final AiTicketSampleClassificationService classification;

    public Setup load(Long agentId, String callerNumber) {
        var provider = providers.getIfAvailable();
        if (provider == null) return null;
        var policy = policies.selectOne(new LambdaQueryWrapper<AiTicketPolicy>()
            .eq(AiTicketPolicy::getAiAgentId, agentId).eq(AiTicketPolicy::getEnabled, true).last("LIMIT 1"));
        if (policy == null || policy.getTicketTemplateId() == null) return null;
        var template = provider.load(policy.getTicketTemplateId(), callerNumber);
        var fields = classification.fields(provider, policy.getTicketTemplateId(), template);
        return new Setup(policy.getTicketTemplateId(), callerNumber, new GuidedIntake(template,
            fields == null ? Set.of() : Set.of(fields.categoryField(), fields.topicField())));
    }

    @Transactional(rollbackFor = Exception.class)
    public AiTicketDraftResponse retain(Setup setup, String callId, Long agentId, boolean confirmed) {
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
        String reviewNote = confirmed ? "客户已确认本次采集内容，待人工核实后建单。"
            : "客户未完成确认，已保留采集信息，请人工补核。";
        draft.setSummary(summary.isBlank() ? reviewNote : summary + "\n\n" + reviewNote);
        draft.setTicketKind(intake.ticketKind());
        draft.setFormDataJson(JsonUtils.toJsonString(intake.values()));
        draft.setMissingFieldsJson(JsonUtils.toJsonString(intake.reviewMissing()));
        draft.setEvidenceJson("[]");
        draft.setVersion(0);
        drafts.insert(draft);
        if (intake.hasInferredFields()) {
            var task = new AiTicketDraftTask();
            task.setPolicyId(GuidedIntake.DRAFT_POLICY_ID);
            task.setAiAgentId(agentId);
            task.setBusinessCallId(callId);
            task.setTriggerType(AiTicketSampleClassificationService.TASK_TYPE);
            task.setStatus("READY");
            task.setCallCompleted(false);
            task.setTranscriptReady(false);
            task.setRetryCount(0);
            task.setVersion(0);
            tasks.insert(task);
        }
        var audit = new AiTicketDraftAudit();
        audit.setDraftId(draft.getId());
        audit.setActionType("GUIDED_RETAIN");
        audit.setAfterDataJson(JsonUtils.toJsonString(draft));
        audit.setRemark(confirmed ? "客户确认后保存待审核草稿" : "通话结束或转接前留存未确认的采集字段");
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
        return view;
    }

    public record Setup(Long templateId, String callerNumber, GuidedIntake intake) { }
}
