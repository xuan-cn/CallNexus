package org.dromara.ai.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.ai.domain.*;
import org.dromara.ai.mapper.*;
import org.dromara.ai.provider.*;
import org.dromara.ai.service.AiTicketBusinessContextProvider;
import org.dromara.ai.service.AiTicketPromptProtocol;
import org.dromara.ai.service.AiTicketSampleClassificationService;
import org.dromara.ai.service.AiAgentAssistStreamService;
import org.dromara.ai.service.GuidedVoiceDraftService;
import org.dromara.ai.domain.response.AiTicketDraftResponse;
import org.dromara.ai.event.AiTicketDraftReadyNoticeEvent;
import org.dromara.ai.service.model.AiTicketModelOutput;
import org.dromara.ai.service.model.AiTicketTemplateContext;
import org.dromara.ai.service.model.AiWorkflowTicketDraftEvent;
import org.dromara.ai.service.model.GuidedIntake;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.json.utils.JsonUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.dromara.common.tenant.helper.TenantHelper;

import java.math.BigDecimal;
import java.util.*;

@Component
@RequiredArgsConstructor
@Slf4j
public class AiTicketDraftGenerator {
    private final AiTicketPolicyMapper policyMapper;
    private final AiTicketPromptVersionMapper promptMapper;
    private final AiTicketDraftMapper draftMapper;
    private final AiAgentMapper agentMapper;
    private final AiModelMapper modelMapper;
    private final AiModelProviderMapper providerMapper;
    private final AiCallRecordingSourceMapper callSourceMapper;
    private final AiCallTranscriptMapper transcriptMapper;
    private final AiCallTranscriptSegmentMapper segmentMapper;
    private final AiRealtimeCallSessionMapper realtimeSessionMapper;
    private final AiIntentRecognitionLogMapper intentLogMapper;
    private final ChatProviderRegistry chatRegistry;
    private final AiTicketPromptProtocol promptProtocol;
    private final AiTicketAutoCreationService autoCreationService;
    private final AiAgentAssistStreamService assistStreamService;
    private final AiTicketDraftAuditMapper auditMapper;
    private final ObjectProvider<AiTicketBusinessContextProvider> contextProviders;
    private final AiTicketSampleClassificationService sampleClassification;
    private final GuidedVoiceDraftService guidedDrafts;
    private final ApplicationEventPublisher eventPublisher;

    @Transactional(rollbackFor = Exception.class)
    public void generate(AiTicketDraftTask task) {
        if (AiTicketSampleClassificationService.TASK_TYPE.equals(task.getTriggerType())) {
            classifyGuidedDraft(task);
            return;
        }
        AiTicketPolicy policy = require(policyMapper.selectById(task.getPolicyId()), "自动工单策略不存在");
        if (!Boolean.TRUE.equals(policy.getEnabled())) throw new SkipGenerationException("自动工单策略已停用");
        AiAgent agent = require(agentMapper.selectById(task.getAiAgentId()), "AI 助手不存在");
        AiCallRecordingSource source = source(task);
        AiCallTranscript transcript = transcript(task);
        String conversation = conversation(transcript);
        if (StringUtils.isBlank(conversation)) throw new SkipGenerationException("本次通话没有可用的转写文本");
        AiTicketBusinessContextProvider contextProvider = contextProviders.getIfAvailable();
        if (contextProvider == null) throw new ServiceException("工单业务上下文提供器未加载");
        if (contextProvider.hasFormalTicket(task.getBusinessCallId())) {
            throw new SkipGenerationException("本次通话已经存在正式工单");
        }
        if (draftMapper.selectCount(new LambdaQueryWrapper<AiTicketDraft>()
            .eq(AiTicketDraft::getSourceCallId, task.getBusinessCallId())
            .eq(AiTicketDraft::getPolicyId, AiWorkflowTicketDraftEvent.WORKFLOW_POLICY_ID)) > 0) {
            throw new SkipGenerationException("本次通话已经保留流程草稿");
        }
        String callerNumber = callerNumber(source);
        AiTicketTemplateContext template = contextProvider.load(policy.getTicketTemplateId(), callerNumber);
        AiTicketPromptVersion promptVersion = activePrompt(policy);
        String promptContent = promptVersion == null ? AiTicketPromptProtocol.DEFAULT_PROMPT : promptVersion.getPromptContent();
        AiRealtimeCallSession voiceSession = voiceSession(task.getBusinessCallId());
        if (voiceSession != null && Boolean.TRUE.equals(voiceSession.getGuidedReviewRequired())) {
            throw new SkipGenerationException("本次通话由对话办事保存待审核草稿");
        }
        IntentInfo intent = intent(voiceSession);
        if (!"MANUAL_TICKET".equals(task.getTriggerType())) {
            enforceIntentPolicy(policy, intent);
        }
        Map<String, Object> defaults = readMap(policy.getDefaultValuesJson());
        String compiled = promptProtocol.compile(promptContent, Map.of(
            "agentName", StringUtils.blankToDefault(agent.getAgentName(), "AI助手"),
            "conversation", conversation,
            "intent", intent.displayName(),
            "customerProfile", StringUtils.blankToDefault(template.customerProfile(), "未识别客户"),
            "ticketTemplateSchema", templateSchema(template),
            "policyDefaults", JsonUtils.toJsonString(defaults),
            "callContext", callContext(source, task)
        ));
        AiTicketModelOutput output = invoke(agent, compiled);
        if (!output.shouldCreate() && !fillTrigger(task.getTriggerType())) {
            throw new SkipGenerationException("模型判断本次通话无需创建工单");
        }
        if (!output.shouldCreate() && "REALTIME_UPDATE".equals(task.getTriggerType())
            && (output.formData() == null || output.formData().isEmpty())
            && StringUtils.isBlank(output.summary())) {
            throw new SkipGenerationException("当前通话还没有可补充的工单信息");
        }
        ValidatedOutput validated = validateOutput(output, template, defaults);
        var classificationFields = "REALTIME_UPDATE".equals(task.getTriggerType()) ? null
            : sampleClassification.fields(contextProvider, policy.getTicketTemplateId(), template);
        var evidence = new ArrayList<>(output.evidence());
        if (classificationFields != null) {
            var outcome = sampleClassification.classify(contextProvider, policy.getTicketTemplateId(), template,
                classificationFields, output.summary(), callerNumber);
            validated = sampleLabels(template, validated, outcome);
            evidence.add(outcome.evidence());
        }
        if (classificationFields == null && !validated.missingFields().isEmpty() && "REJECT_DRAFT".equals(policy.getMissingRequiredAction())
            && !"AUTO_CREATE".equals(policy.getCreationMode())) {
            throw new SkipGenerationException("工单必填字段缺失：" + String.join(",", validated.missingFields()));
        }
        AiTicketDraft draft = new AiTicketDraft();
        draft.setPolicyId(policy.getId());
        draft.setAiAgentId(agent.getId());
        draft.setSourceCallId(task.getBusinessCallId());
        draft.setCustomerId(template.customerId());
        draft.setCallerNumber(callerNumber);
        draft.setTicketTemplateId(policy.getTicketTemplateId());
        draft.setPromptVersionId(promptVersion == null ? null : promptVersion.getId());
        draft.setConfidence(validated.confidence());
        draft.setStatus(validated.confidence().compareTo(policy.getConfidenceThreshold()) < 0
            ? "LOW_CONFIDENCE" : "PENDING_REVIEW");
        draft.setTitle(limit(output.title(), 256));
        draft.setSummary(limit(output.summary(), 4000));
        draft.setFormDataJson(JsonUtils.toJsonString(validated.formData()));
        applySuggestedDeptColumns(draft, validated.formData());
        draft.setMissingFieldsJson(JsonUtils.toJsonString(validated.missingFields()));
        draft.setEvidenceJson(JsonUtils.toJsonString(evidence));
        draft.setVersion(0);
        if (contextProvider.hasFormalTicket(task.getBusinessCallId())) {
            throw new SkipGenerationException("本次通话已经存在正式工单");
        }
        AiTicketDraft existing = draftMapper.selectOne(new LambdaQueryWrapper<AiTicketDraft>()
            .eq(AiTicketDraft::getPolicyId, policy.getId())
            .eq(AiTicketDraft::getSourceCallId, task.getBusinessCallId()).last("LIMIT 1"));
        if (existing != null) {
            existing = draftMapper.selectById(existing.getId());
            if (existing == null || !List.of("GENERATING", "PENDING_REVIEW", "LOW_CONFIDENCE", "FAILED").contains(existing.getStatus())) {
                throw new SkipGenerationException("本次通话已经生成过工单草稿");
            }
            preserveManualEdits(existing, draft, template);
            draft.setId(existing.getId());
            draft.setVersion(existing.getVersion());
            if (draftMapper.updateById(draft) != 1) {
                throw new ServiceException("工单草稿已被坐席修改，将使用最新版本重新生成");
            }
            AiTicketDraft saved = draftMapper.selectById(draft.getId());
            audit(saved.getId(), "REALTIME_UPDATE".equals(task.getTriggerType()) ? "REALTIME_UPDATE" : "REGENERATE_UPDATE",
                existing, saved, "按当前通话内容更新工单草稿");
            complete(policy, task, saved, template, classificationFields != null);
            return;
        }
        try {
            draftMapper.insert(draft);
            audit(draft.getId(), "REALTIME_UPDATE".equals(task.getTriggerType()) ? "REALTIME_CREATE" : "GENERATE",
                null, draft, "根据通话内容生成工单草稿");
            complete(policy, task, draft, template, classificationFields != null);
        } catch (DuplicateKeyException exception) {
            throw new SkipGenerationException("本次通话已经生成过工单草稿");
        }
    }

    private AiTicketDraft pendingGuidedDraft(AiTicketDraftTask task) {
        var draft = draftMapper.selectOne(new LambdaQueryWrapper<AiTicketDraft>()
            .eq(AiTicketDraft::getSourceCallId, task.getBusinessCallId())
            .eq(AiTicketDraft::getAiAgentId, task.getAiAgentId())
            .eq(AiTicketDraft::getPolicyId, GuidedIntake.DRAFT_POLICY_ID).last("LIMIT 1"));
        if (draft == null || !"PENDING_REVIEW".equals(draft.getStatus())
            || !Integer.valueOf(0).equals(draft.getVersion())) {
            throw new SkipGenerationException("草稿已变更或进入审核，跳过后台分类");
        }
        return draft;
    }

    // 模型请求不占用建单事务；写回时重新校验草稿状态和版本。
    public GuidedTicketAnalysis.Result prepareGuidedAnalysis(AiTicketDraftTask task) {
        var draft = pendingGuidedDraft(task);
        var session = voiceSession(task.getBusinessCallId());
        if (session != null && session.getEndedAt() == null && task.getCreateTime() != null
            && task.getCreateTime().toInstant().plus(java.time.Duration.ofHours(6)).isAfter(java.time.Instant.now())) return null;
        try {
            if (session == null || session.getEndedAt() == null || !task.getAiAgentId().equals(session.getAiAgentId())) {
                throw new ServiceException("通话结束状态未确认");
            }
            var agent = agentMapper.selectById(task.getAiAgentId());
            if (agent == null || !Boolean.TRUE.equals(agent.getEnabled()) || !Boolean.TRUE.equals(agent.getGuidedServiceEnabled())
                || agent.getTicketAnalysisModelId() == null) throw new ServiceException("未启用工单分析");
            var template = contextProviders.getObject().load(draft.getTicketTemplateId(), draft.getCallerNumber());
            var transcript = transcript(task);
            var segments = finalSegments(transcript);
            var lines = segments.stream().filter(s -> "客户".equals(speaker(s.getSpeaker())))
                .map(AiCallTranscriptSegment::getTextContent).filter(StringUtils::isNotBlank).toList();
            if (lines.isEmpty()) throw new ServiceException("缺少客户转写");
            Map<String, Object> fields = JsonUtils.parseMap(draft.getFormDataJson());
            String input = JsonUtils.toJsonString(Map.of("title", Objects.toString(draft.getTitle(), ""),
                "summary", Objects.toString(draft.getSummary(), ""), "formData", fields,
                "ticketKind", Objects.toString(draft.getTicketKind(), ""), "conversation", conversation(transcript, segments)));
            var result = analyze(agent, "GUIDED_TICKET_ANALYSIS", List.of(
                new ChatMessage("system", "业务口径（仅参考分类和填写规则）：\n" + Objects.toString(agent.getGuidedBusinessPrompt(), "")
                    + "\n模板：" + templateSchema(template) + "\n" + GuidedTicketAnalysis.PROMPT),
                new ChatMessage("user", input)));
            String content = result.content();
            int start = content.indexOf('{');
            int end = content.lastIndexOf('}');
            if (start < 0 || end <= start) throw new ServiceException("话后分析未返回有效 JSON");
            var json = JsonUtils.getObjectMapper().readTree(content.substring(start, end + 1));
            return GuidedTicketAnalysis.merge(json, template, fields, draft.getTicketKind(), lines);
        } catch (Exception ex) {
            log.warn("办事分析未完成，保留原草稿，draftId={}，errorType={}", draft.getId(), ex.getClass().getSimpleName());
            return new GuidedTicketAnalysis.Result(draft.getTitle(), draft.getSummary(), draft.getTicketKind(),
                readMap(draft.getFormDataJson()), "话后分析不可用，已保留原始采集内容，请人工审核");
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void applyGuidedAnalysis(AiTicketDraftTask task, GuidedTicketAnalysis.Result result) {
        var draft = pendingGuidedDraft(task);
        var context = contextProviders.getObject();
        if (context.hasFormalTicket(task.getBusinessCallId())) throw new SkipGenerationException("本次通话已建单");
        var template = context.load(draft.getTicketTemplateId(), draft.getCallerNumber());
        var fields = sampleClassification.fields(context, draft.getTicketTemplateId(), template);
        var values = new LinkedHashMap<>(result.fields());
        if (result.review() == null) {
            GuidedTicketAnalysis.syncDescription(template, values, draft.getSummary(), result.summary());
        }
        var evidence = new ArrayList<Map<String, Object>>();
        if (fields != null) {
            var sample = sampleClassification.classify(context, draft.getTicketTemplateId(), template, fields,
                result.summary(), draft.getCallerNumber());
            evidence.add(sample.evidence());
            var original = readMap(draft.getFormDataJson());
            if (!original.containsKey(fields.categoryField()) && !original.containsKey(fields.topicField())) {
                values.putAll(sample.values());
            }
        }
        Set<String> missing = new LinkedHashSet<>(readList(draft.getMissingFieldsJson()));
        template.fields().stream().filter(AiTicketTemplateContext.Field::required)
            .map(AiTicketTemplateContext.Field::code).forEach(missing::add);
        missing.removeIf(code -> !empty(values.get(code)));
        String review = result.review();
        if (!incompatibleSelections(template, values).isEmpty()) review = "分类依赖不匹配，需人工核验";
        int saved = draftMapper.update(null, new LambdaUpdateWrapper<AiTicketDraft>()
            .eq(AiTicketDraft::getId, draft.getId()).eq(AiTicketDraft::getVersion, 0)
            .eq(AiTicketDraft::getStatus, "PENDING_REVIEW")
            .set(AiTicketDraft::getTitle, result.title()).set(AiTicketDraft::getSummary, result.summary())
            .set(AiTicketDraft::getTicketKind, result.kind()).set(AiTicketDraft::getFailureReason, review)
            .set(AiTicketDraft::getFormDataJson, JsonUtils.toJsonString(values))
            .set(AiTicketDraft::getMissingFieldsJson, JsonUtils.toJsonString(missing))
            .set(AiTicketDraft::getEvidenceJson, JsonUtils.toJsonString(evidence))
            .setSql("version = version + 1"));
        if (saved != 1) throw new SkipGenerationException("草稿已变更，未覆盖人工结果");
        var current = draftMapper.selectById(draft.getId());
        audit(draft.getId(), "GUIDED_ANALYSIS", draft, current, review == null ? "话后工单分析完成" : review);
        if (review == null && !GuidedVoiceDraftService.REVIEW_RETAIN.equals(task.getTriggerType())) {
            var view = response(current);
            switch (task.getTriggerType()) {
                case GuidedVoiceDraftService.CONFIRMED_RETAIN -> guidedDrafts.attemptConfirmedAutoCreation(view);
                case AiTicketAutoCreationService.HANGUP_RETAIN -> guidedDrafts.attemptHangupAutoCreation(view);
                case AiTicketAutoCreationService.CONSULTATION_RETAIN -> guidedDrafts.attemptConsultationAutoCreation(view);
                default -> throw new SkipGenerationException("未知的办事分析来源");
            }
        }
        publishAfterCommit(task.getBusinessCallId(), response(draftMapper.selectById(draft.getId())));
    }

    private void classifyGuidedDraft(AiTicketDraftTask task) {
        var draft = pendingGuidedDraft(task);
        var context = contextProviders.getIfAvailable();
        if (context == null) throw new SkipGenerationException("工单业务上下文提供器未加载");
        var template = context.load(draft.getTicketTemplateId(), null);
        var fields = sampleClassification.fields(context, draft.getTicketTemplateId(), template);
        if (fields == null) throw new SkipGenerationException("当前模板未启用样本分类");
        String summary = draft.getSummary();
        if (summary != null) {
            int note = summary.lastIndexOf("\n\n客户");
            if (note >= 0) summary = summary.substring(0, note);
        }
        var outcome = sampleClassification.classify(context, draft.getTicketTemplateId(), template, fields,
            summary, draft.getCallerNumber());
        var labeled = sampleLabels(template, new ValidatedOutput(readMap(draft.getFormDataJson()),
            readList(draft.getMissingFieldsJson()), draft.getConfidence()), outcome);
        int saved = draftMapper.update(null, new LambdaUpdateWrapper<AiTicketDraft>()
            .eq(AiTicketDraft::getId, draft.getId()).eq(AiTicketDraft::getVersion, draft.getVersion())
            .eq(AiTicketDraft::getStatus, "PENDING_REVIEW")
            .set(AiTicketDraft::getFormDataJson, JsonUtils.toJsonString(labeled.formData()))
            .set(AiTicketDraft::getMissingFieldsJson, JsonUtils.toJsonString(labeled.missingFields()))
            .set(AiTicketDraft::getEvidenceJson, JsonUtils.toJsonString(List.of(outcome.evidence())))
            .setSql("version = version + 1"));
        if (saved != 1) throw new SkipGenerationException("草稿已被坐席修改，未覆盖人工结果");
        var current = draftMapper.selectById(draft.getId());
        audit(draft.getId(), "SAMPLE_CLASSIFICATION", draft, current, "向待审核草稿追加样本分类建议");
        publishAfterCommit(task.getBusinessCallId(), response(current));
    }

    private static ValidatedOutput sampleLabels(AiTicketTemplateContext template, ValidatedOutput output,
                                                AiTicketSampleClassificationService.Outcome classification) {
        if (classification.values().isEmpty()) return output;
        var values = new LinkedHashMap<>(output.formData());
        values.putAll(classification.values());
        incompatibleSelections(template, values).forEach(values::remove);
        Set<String> missing = new LinkedHashSet<>(output.missingFields());
        missing.removeIf(code -> !empty(values.get(code)));
        template.fields().stream().filter(AiTicketTemplateContext.Field::required)
            .filter(field -> empty(values.get(field.code()))).map(AiTicketTemplateContext.Field::code).forEach(missing::add);
        return new ValidatedOutput(values, List.copyOf(missing), output.confidence());
    }

    private void preserveManualEdits(AiTicketDraft existing, AiTicketDraft generated,
                                     AiTicketTemplateContext template) {
        ManualOverrides overrides = manualOverrides(existing.getId());
        if (overrides.title()) generated.setTitle(existing.getTitle());
        if (overrides.summary()) generated.setSummary(existing.getSummary());
        if (overrides.fieldCodes().isEmpty()) return;

        Map<String, Object> generatedValues = readMap(generated.getFormDataJson());
        Map<String, Object> existingValues = readMap(existing.getFormDataJson());
        for (String code : overrides.fieldCodes()) {
            if (existingValues.containsKey(code)) generatedValues.put(code, existingValues.get(code));
            else generatedValues.remove(code);
        }
        // Keep the reviewed parent when a fresh model output would invalidate a manually chosen child.
        for (var field : template.fields()) {
            String parent = field.parentFieldCode();
            if (parent != null && overrides.fieldCodes().contains(field.code())
                && !overrides.fieldCodes().contains(parent) && !empty(generatedValues.get(field.code()))
                && !field.matchesParent(generatedValues.get(field.code()), generatedValues.get(parent))) {
                if (existingValues.containsKey(parent)) generatedValues.put(parent, existingValues.get(parent));
                else generatedValues.remove(parent);
            }
        }
        List<String> incompatible = incompatibleSelections(template, generatedValues);
        incompatible.stream().filter(code -> !overrides.fieldCodes().contains(code)).forEach(generatedValues::remove);
        Set<String> missing = new LinkedHashSet<>(readList(generated.getMissingFieldsJson()));
        missing.removeIf(code -> !empty(generatedValues.get(code)));
        template.fields().stream().filter(AiTicketTemplateContext.Field::required)
            .filter(field -> empty(generatedValues.get(field.code())))
            .map(AiTicketTemplateContext.Field::code)
            .forEach(missing::add);
        incompatible.stream().filter(overrides.fieldCodes()::contains).forEach(missing::add);
        generated.setFormDataJson(JsonUtils.toJsonString(generatedValues));
        applySuggestedDeptColumns(generated, generatedValues);
        generated.setMissingFieldsJson(JsonUtils.toJsonString(missing));
    }

    /** 转办部门写入草稿表独立字段，不直接落正式工单 assign_dept_* */
    private void applySuggestedDeptColumns(AiTicketDraft draft, Map<String, Object> formData) {
        if (draft == null || formData == null || formData.isEmpty()) {
            return;
        }
        String code = firstText(formData, "suggestedDeptCode", "assignDeptCode", "转办部门编码");
        String name = firstText(formData, "suggestedDeptName", "assignDeptName", "转办部门");
        if (StringUtils.isNotBlank(code)) {
            draft.setSuggestedDeptCode(limit(code, 64));
        }
        if (StringUtils.isNotBlank(name)) {
            draft.setSuggestedDeptName(limit(name, 128));
        }
    }

    private String firstText(Map<String, Object> formData, String... keys) {
        for (String key : keys) {
            Object value = formData.get(key);
            if (value == null) {
                continue;
            }
            String text = String.valueOf(value).trim();
            if (!text.isEmpty() && !"null".equalsIgnoreCase(text)) {
                return text;
            }
        }
        return null;
    }

    private ManualOverrides manualOverrides(Long draftId) {
        boolean title = false;
        boolean summary = false;
        Set<String> fieldCodes = new LinkedHashSet<>();
        List<AiTicketDraftAudit> edits = auditMapper.selectList(new LambdaQueryWrapper<AiTicketDraftAudit>()
            .eq(AiTicketDraftAudit::getDraftId, draftId)
            .eq(AiTicketDraftAudit::getActionType, "EDIT")
            .orderByAsc(AiTicketDraftAudit::getId));
        for (AiTicketDraftAudit edit : edits) {
            Map<String, Object> before = readMap(edit.getBeforeDataJson());
            Map<String, Object> after = readMap(edit.getAfterDataJson());
            title |= !Objects.equals(before.get("title"), after.get("title"));
            summary |= !Objects.equals(before.get("summary"), after.get("summary"));
            Map<String, Object> beforeValues = nestedFormData(before.get("formDataJson"));
            Map<String, Object> afterValues = nestedFormData(after.get("formDataJson"));
            Set<String> codes = new LinkedHashSet<>(beforeValues.keySet());
            codes.addAll(afterValues.keySet());
            codes.stream().filter(code -> !Objects.equals(beforeValues.get(code), afterValues.get(code)))
                .forEach(fieldCodes::add);
        }
        return new ManualOverrides(title, summary, fieldCodes);
    }

    private Map<String, Object> nestedFormData(Object value) {
        return value instanceof String json ? readMap(json) : new LinkedHashMap<>();
    }

    private void complete(AiTicketPolicy policy, AiTicketDraftTask task, AiTicketDraft draft, AiTicketTemplateContext template, boolean sampleReview) {
        if (!sampleReview && "CALL_ENDED".equals(task.getTriggerType())
            && !agentHandled(task.getBusinessCallId())
            && incompatibleSelections(template, readMap(draft.getFormDataJson())).isEmpty()) {
            autoCreationService.attempt(policy, draft);
        }
        AiTicketDraft saved = draftMapper.selectById(draft.getId());
        publishAfterCommit(task.getBusinessCallId(), response(saved));
        publishDraftReadyNotice(saved);
    }
    /** Notify agents when draft is pending review; skip if already created. */
    private void publishDraftReadyNotice(AiTicketDraft draft) {
        if (draft == null || draft.getId() == null || draft.getFormalTicketId() != null) {
            return;
        }
        String status = draft.getStatus() == null ? "" : draft.getStatus().trim().toUpperCase();
        if (!"PENDING_REVIEW".equals(status) && !"LOW_CONFIDENCE".equals(status)) {
            return;
        }
        eventPublisher.publishEvent(new AiTicketDraftReadyNoticeEvent(
            draft.getId(),
            draft.getTitle(),
            draft.getCallerNumber(),
            draft.getStatus(),
            draft.getVersion(),
            draft.getSourceCallId()
        ));
    }

    private void publishAfterCommit(String businessCallId, AiTicketDraftResponse response) {
        String tenantId = TenantHelper.getTenantId();
        Runnable publish = () -> assistStreamService.publishTicketDraft(tenantId, businessCallId, response);
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { publish.run(); }
            });
        } else {
            publish.run();
        }
    }

    private AiTicketDraftResponse response(AiTicketDraft value) {
        AiTicketDraftResponse response = new AiTicketDraftResponse();
        response.setId(value.getId());
        response.setAiAgentId(value.getAiAgentId());
        response.setSourceCallId(value.getSourceCallId());
        response.setCustomerId(value.getCustomerId());
        response.setCallerNumber(value.getCallerNumber());
        response.setTicketTemplateId(value.getTicketTemplateId());
        response.setStatus(value.getStatus());
        response.setConfidence(value.getConfidence());
        response.setTitle(value.getTitle());
        response.setTicketKind(value.getTicketKind());
        response.setSummary(value.getSummary());
        response.setFormData(readMap(value.getFormDataJson()));
        response.setMissingFields(readList(value.getMissingFieldsJson()));
        response.setGuidedDraft(Objects.equals(value.getPolicyId(), GuidedIntake.DRAFT_POLICY_ID));
        if (StringUtils.isNotBlank(value.getEvidenceJson())) {
            response.setEvidence(JsonUtils.parseArray(value.getEvidenceJson(), Map.class).stream()
                .map(item -> (Map<String, Object>) item).toList());
        }
        response.setFailureReason(value.getFailureReason());
        response.setFormalTicketId(value.getFormalTicketId());
        response.setVersion(value.getVersion());
        return response;
    }

    private void audit(Long draftId, String action, Object before, Object after, String remark) {
        AiTicketDraftAudit audit = new AiTicketDraftAudit();
        audit.setDraftId(draftId);
        audit.setActionType(action);
        audit.setBeforeDataJson(JsonUtils.toJsonString(before));
        audit.setAfterDataJson(JsonUtils.toJsonString(after));
        audit.setRemark(remark);
        auditMapper.insert(audit);
    }

    private AiTicketModelOutput invoke(AiAgent agent, String prompt) {
        ChatResult result = analyze(agent, "TICKET_DRAFT", List.of(
            new ChatMessage("system", prompt), new ChatMessage("user", "请生成本次通话的待审核工单草稿。")));
        return parse(result.content());
    }

    private ChatResult analyze(AiAgent agent, String scene, List<ChatMessage> messages) {
        return TicketAnalysisRouting.execute(agent, (modelId, tokens) -> {
            AiModel model = require(modelMapper.selectById(modelId), "工单分析模型不存在");
            if (!Boolean.TRUE.equals(model.getEnabled()) || !"CHAT".equals(model.getCapability())) {
                throw new ServiceException("工单分析模型不可用");
            }
            AiModelProvider provider = require(providerMapper.selectById(model.getProviderId()), "AI 模型服务商不存在");
            if (!Boolean.TRUE.equals(provider.getEnabled())) throw new ServiceException("工单分析模型服务商未启用");
            long start = System.nanoTime();
            try {
                ChatResult result = chatRegistry.get(provider.getProviderType()).chat(
                    new ChatRequest(provider, model, messages, agent.getTemperature(), tokens));
                if (result == null || StringUtils.isBlank(result.content())) throw new ServiceException("工单分析模型未返回内容");
                return result;
            } finally {
                log.info("AI 分析调用 scene={} agentId={} modelId={} model={} elapsedMs={}",
                    scene, agent.getId(), modelId, model.getModelCode(), (System.nanoTime() - start) / 1_000_000);
            }
        });
    }

    public String summarizeCustomer(Long aiAgentId, String conversation) {
        AiAgent agent = require(agentMapper.selectById(aiAgentId), "AI 助手不存在");
        ChatResult result = analyze(agent, "CUSTOMER_SUMMARY", List.of(
                new ChatMessage("system", "请将人工坐席与客户的通话整理成简洁、客观的客户资料摘要。保留客户诉求、关键事实、明确意向和后续事项；不要编造，不要使用 Markdown，只输出摘要正文。"),
                new ChatMessage("user", conversation)
            ));
        return limit(result.content().trim(), 4000);
    }

    private AiTicketModelOutput parse(String content) {
        if (StringUtils.isBlank(content)) throw new ServiceException("AI 工单模型返回为空");
        String json = content.trim();
        int start = json.indexOf('{');
        int end = json.lastIndexOf('}');
        if (start < 0 || end <= start) throw new ServiceException("AI 工单模型未返回 JSON 对象");
        try {
            JsonNode root = JsonUtils.getObjectMapper().readTree(json.substring(start, end + 1));
            if (!root.isObject()) throw new ServiceException("AI 工单模型返回格式无效");
            Map<String, Object> formData = root.path("formData").isObject()
                ? JsonUtils.getObjectMapper().convertValue(root.path("formData"), LinkedHashMap.class) : new LinkedHashMap<>();
            List<String> missing = root.path("missingFields").isArray()
                ? JsonUtils.getObjectMapper().convertValue(root.path("missingFields"), List.class) : new ArrayList<>();
            List<Map<String, Object>> evidence = new ArrayList<>();
            if (root.path("evidence").isArray()) {
                for (var item : root.path("evidence")) {
                    // Only the classification service can attach a verified sample reference.
                    if (item.isObject() && !AiTicketSampleClassificationService.EVIDENCE_TYPE.equals(item.path("type").asText())) {
                        evidence.add(JsonUtils.getObjectMapper().convertValue(item, LinkedHashMap.class));
                    }
                }
            }
            BigDecimal confidence = root.has("confidence") && root.get("confidence").isNumber()
                ? root.get("confidence").decimalValue() : BigDecimal.ZERO;
            return new AiTicketModelOutput(root.path("shouldCreate").asBoolean(false), root.path("title").asText(""),
                root.path("summary").asText(""), formData, missing, evidence, confidence);
        } catch (ServiceException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new ServiceException("AI 工单模型 JSON 解析失败：" + exception.getMessage());
        }
    }

    private ValidatedOutput validateOutput(AiTicketModelOutput output, AiTicketTemplateContext template,
                                           Map<String, Object> policyDefaults) {
        Map<String, AiTicketTemplateContext.Field> allowed = template.fieldMap();
        Map<String, Object> values = new LinkedHashMap<>();
        for (AiTicketTemplateContext.Field field : template.fields()) {
            Object defaultValue = policyDefaults.containsKey(field.code()) ? policyDefaults.get(field.code()) : field.defaultValue();
            if (validType(field, defaultValue)) values.put(field.code(), defaultValue);
        }
        output.formData().forEach((code, value) -> {
            AiTicketTemplateContext.Field field = allowed.get(code);
            if (field != null && validType(field, value)) values.put(code, value);
        });
        Set<String> missing = new LinkedHashSet<>();
        incompatibleSelections(template, values).forEach(values::remove);
        output.missingFields().stream().filter(allowed::containsKey).forEach(missing::add);
        template.fields().stream().filter(AiTicketTemplateContext.Field::required)
            .filter(field -> empty(values.get(field.code()))).map(AiTicketTemplateContext.Field::code).forEach(missing::add);
        missing.removeIf(code -> !empty(values.get(code)));
        BigDecimal confidence = output.confidence() == null ? BigDecimal.ZERO
            : output.confidence().max(BigDecimal.ZERO).min(BigDecimal.ONE);
        return new ValidatedOutput(values, new ArrayList<>(missing), confidence);
    }

    static List<String> incompatibleSelections(AiTicketTemplateContext template, Map<String, Object> values) {
        return template.fields().stream()
            .filter(field -> field.parentFieldCode() != null && !empty(values.get(field.code())))
            .filter(field -> !field.matchesParent(values.get(field.code()), values.get(field.parentFieldCode())))
            .map(AiTicketTemplateContext.Field::code)
            .toList();
    }

    private boolean validType(AiTicketTemplateContext.Field field, Object value) {
        if (empty(value) || "FILE".equals(field.type())) return false;
        if ("NUMBER".equals(field.type())) {
            try { new BigDecimal(String.valueOf(value)); return true; } catch (Exception ignored) { return false; }
        }
        if (Set.of("CHECKBOX", "MULTI_SELECT").contains(field.type()) && !(value instanceof Collection<?>)) return false;
        if (Set.of("RADIO", "SELECT").contains(field.type()) && !field.options().isEmpty()
            && !field.options().contains(String.valueOf(value))) return false;
        return true;
    }

    private String conversation(AiCallTranscript transcript) {
        return conversation(transcript, finalSegments(transcript));
    }

    private List<AiCallTranscriptSegment> finalSegments(AiCallTranscript transcript) {
        if (StringUtils.isNotBlank(transcript.getBusinessCallId())) {
            // 智能体阶段和转人工后的坐席阶段可能不在同一条转写记录里，按整通电话取对话。
            return segmentMapper.selectList(new LambdaQueryWrapper<AiCallTranscriptSegment>()
                .eq(AiCallTranscriptSegment::getBusinessCallId, transcript.getBusinessCallId())
                .eq(AiCallTranscriptSegment::getFinalResult, true)
                .last("ORDER BY IFNULL(message_time, create_time) ASC, id ASC"));
        }
        return segmentMapper.selectList(new LambdaQueryWrapper<AiCallTranscriptSegment>()
            .eq(AiCallTranscriptSegment::getTranscriptId, transcript.getId())
            .eq(AiCallTranscriptSegment::getFinalResult, true)
            .orderByAsc(AiCallTranscriptSegment::getSentenceIndex).orderByAsc(AiCallTranscriptSegment::getMessageTime));
    }

    private boolean fillTrigger(String triggerType) {
        return "MANUAL_TICKET".equals(triggerType) || "REALTIME_UPDATE".equals(triggerType);
    }

    private boolean agentHandled(String businessCallId) {
        return StringUtils.isNotBlank(businessCallId) && segmentMapper.selectCount(new LambdaQueryWrapper<AiCallTranscriptSegment>()
            .eq(AiCallTranscriptSegment::getBusinessCallId, businessCallId)
            .eq(AiCallTranscriptSegment::getSpeaker, "AGENT")) > 0;
    }

    private String conversation(AiCallTranscript transcript, List<AiCallTranscriptSegment> segments) {
        if (segments.isEmpty()) return transcript.getFullText();
        return segments.stream().map(segment -> speaker(segment.getSpeaker()) + "：" + segment.getTextContent())
            .reduce((left, right) -> left + "\n" + right).orElse(transcript.getFullText());
    }

    private AiRealtimeCallSession voiceSession(String businessCallId) {
        return realtimeSessionMapper.selectOne(new LambdaQueryWrapper<AiRealtimeCallSession>()
            .eq(AiRealtimeCallSession::getBusinessCallId, businessCallId)
            .orderByDesc(AiRealtimeCallSession::getCreateTime).last("LIMIT 1"));
    }

    private IntentInfo intent(AiRealtimeCallSession session) {
        if (session == null || session.getConversationId() == null) return new IntentInfo(null, "未识别");
        AiIntentRecognitionLog log = intentLogMapper.selectOne(new LambdaQueryWrapper<AiIntentRecognitionLog>()
            .eq(AiIntentRecognitionLog::getConversationId, session.getConversationId())
            .eq(AiIntentRecognitionLog::getRecognitionStatus, "MATCHED")
            .orderByDesc(AiIntentRecognitionLog::getCreateTime).last("LIMIT 1"));
        return log == null ? new IntentInfo(null, "未识别")
            : new IntentInfo(log.getIntentCode(), StringUtils.blankToDefault(log.getIntentName(), log.getIntentCode()));
    }

    private void enforceIntentPolicy(AiTicketPolicy policy, IntentInfo intent) {
        List<String> included = readList(policy.getIncludeIntentsJson());
        List<String> excluded = readList(policy.getExcludeIntentsJson());
        if (intent.code() != null && excluded.contains(intent.code())) {
            throw new SkipGenerationException("本次通话命中排除意图：" + intent.displayName());
        }
        if (!included.isEmpty() && (intent.code() == null || !included.contains(intent.code()))) {
            throw new SkipGenerationException("本次通话未命中允许生成工单的意图");
        }
    }

    private String speaker(String speaker) {
        if ("CUSTOMER".equals(speaker) || "USER".equals(speaker)) return "客户";
        if ("AGENT".equals(speaker)) return "坐席";
        if ("AI".equals(speaker) || "ASSISTANT".equals(speaker)) return "AI助手";
        return "未知角色";
    }

    private String templateSchema(AiTicketTemplateContext template) {
        List<Map<String, Object>> fields = template.fields().stream().map(field -> {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("code", field.code()); value.put("name", field.name()); value.put("type", field.type());
            value.put("required", field.required()); value.put("options", field.options());
            if (!field.optionLabels().isEmpty()) value.put("optionLabels", field.optionLabels());
            if (field.parentFieldCode() != null) {
                value.put("parentFieldCode", field.parentFieldCode());
                value.put("allowedParentValues", field.allowedParentValues());
            }
            return value;
        }).toList();
        return JsonUtils.toJsonString(Map.of("templateName", template.templateName(), "fields", fields));
    }

    private String callContext(AiCallRecordingSource source, AiTicketDraftTask task) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("direction", source == null ? null : source.getDirection());
        value.put("callerNumber", source == null ? null : source.getCallerNumber());
        value.put("calledNumber", source == null ? null : source.getCalledNumber());
        value.put("durationSeconds", source == null ? null : source.getDurationSeconds());
        if (StringUtils.isNotBlank(task.getContextJson())) value.put("completion", readMap(task.getContextJson()));
        return JsonUtils.toJsonString(value);
    }

    private AiCallRecordingSource source(AiTicketDraftTask task) {
        AiCallRecordingSource source = task.getCallSessionId() == null ? null : callSourceMapper.selectById(task.getCallSessionId());
        if (source == null) source = callSourceMapper.selectOne(new LambdaQueryWrapper<AiCallRecordingSource>()
            .eq(AiCallRecordingSource::getBusinessCallId, task.getBusinessCallId()).last("LIMIT 1"));
        return source;
    }

    private AiCallTranscript transcript(AiTicketDraftTask task) {
        AiCallTranscript transcript = task.getTranscriptId() == null ? null : transcriptMapper.selectById(task.getTranscriptId());
        if (transcript == null) transcript = transcriptMapper.selectOne(new LambdaQueryWrapper<AiCallTranscript>()
            .eq(AiCallTranscript::getBusinessCallId, task.getBusinessCallId()).eq(AiCallTranscript::getStatus, "SUCCESS")
            .orderByDesc(AiCallTranscript::getFinishedAt).last("LIMIT 1"));
        return require(transcript, "通话转写不存在");
    }

    private AiTicketPromptVersion activePrompt(AiTicketPolicy policy) {
        if (policy.getActivePromptVersionId() == null) return null;
        AiTicketPromptVersion version = promptMapper.selectById(policy.getActivePromptVersionId());
        return version != null && "PUBLISHED".equals(version.getStatus()) ? version : null;
    }

    private String callerNumber(AiCallRecordingSource source) {
        if (source == null) return null;
        return "OUTBOUND".equals(source.getDirection()) ? source.getCalledNumber() : source.getCallerNumber();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readMap(String json) {
        if (StringUtils.isBlank(json)) return new LinkedHashMap<>();
        try { return JsonUtils.getObjectMapper().readValue(json, LinkedHashMap.class); }
        catch (Exception ignored) { return new LinkedHashMap<>(); }
    }

    private List<String> readList(String json) {
        if (StringUtils.isBlank(json)) return List.of();
        try {
            return JsonUtils.getObjectMapper().readValue(json,
                JsonUtils.getObjectMapper().getTypeFactory().constructCollectionType(List.class, String.class));
        } catch (Exception ignored) {
            return List.of();
        }
    }

    private static boolean empty(Object value) {
        return value == null || value instanceof String text && StringUtils.isBlank(text)
            || value instanceof Collection<?> collection && collection.isEmpty();
    }

    private String limit(String value, int max) {
        if (value == null) return null;
        return value.length() <= max ? value : value.substring(0, max);
    }

    private <T> T require(T value, String message) {
        if (value == null) throw new ServiceException(message);
        return value;
    }

    private record ValidatedOutput(Map<String, Object> formData, List<String> missingFields, BigDecimal confidence) {
    }

    private record ManualOverrides(boolean title, boolean summary, Set<String> fieldCodes) {
    }

    private record IntentInfo(String code, String displayName) {
    }

    public static class SkipGenerationException extends RuntimeException {
        public SkipGenerationException(String message) { super(message); }
    }
}
