package org.dromara.ai.service.impl;

import org.dromara.ai.workflow.handler.DtmfCaptureNodeHandler;
import org.dromara.ai.workflow.handler.SubflowReturnNodeHandler;
import org.dromara.ai.workflow.handler.SpokenDigitCapture;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.ai.domain.AiWorkflow;
import org.dromara.ai.domain.AiAgentWorkflowBinding;
import org.dromara.ai.domain.AiWorkflowExecution;
import org.dromara.ai.domain.AiWorkflowNodeLog;
import org.dromara.ai.domain.AiWorkflowVersion;
import org.dromara.ai.domain.AiWorkflowWait;
import org.dromara.ai.domain.request.AiWorkflowTestInputRequest;
import org.dromara.ai.domain.request.AiWorkflowTestStartRequest;
import org.dromara.ai.domain.response.AiWorkflowNodeTraceResponse;
import org.dromara.ai.domain.response.AiWorkflowTicketPreview;
import org.dromara.ai.service.model.AiWorkflowTicketDraftEvent;
import org.dromara.ai.service.model.AiBusinessCapabilitySnapshot;
import org.dromara.ai.domain.response.AiWorkflowTestExecutionResponse;
import org.dromara.ai.domain.response.AiWorkflowVoiceExecutionResponse;
import org.dromara.ai.domain.response.AiChatTurnResult;
import org.dromara.ai.mapper.AiAgentWorkflowBindingMapper;
import org.dromara.ai.mapper.AiWorkflowExecutionMapper;
import org.dromara.ai.mapper.AiWorkflowMapper;
import org.dromara.ai.mapper.AiWorkflowNodeLogMapper;
import org.dromara.ai.mapper.AiWorkflowVersionMapper;
import org.dromara.ai.mapper.AiWorkflowWaitMapper;
import org.dromara.ai.knowledge.KnowledgeTextUtils;
import org.dromara.ai.service.AiWorkflowRuntimeService;
import org.dromara.ai.workflow.AiWorkflowNodeContext;
import org.dromara.ai.workflow.AiWorkflowNodeHandlerRegistry;
import org.dromara.ai.workflow.AiWorkflowNodeResult;
import org.dromara.ai.workflow.AiWorkflowConversationRules;
import org.dromara.ai.workflow.AiWorkflowAnswerPolicy;
import org.dromara.ai.workflow.AiDialogueUnderstandingService;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Optional;
import java.util.Set;

@Service
@RequiredArgsConstructor
@Slf4j
public class AiWorkflowRuntimeServiceImpl implements AiWorkflowRuntimeService, org.springframework.context.ApplicationEventPublisherAware {
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final int MAX_NODES_PER_RESUME = 50;
    private static final int MAX_NODES_PER_EXECUTION = 500;

    private final AiWorkflowMapper workflowMapper;
    private final AiWorkflowVersionMapper versionMapper;
    private final AiWorkflowExecutionMapper executionMapper;
    private final AiWorkflowNodeLogMapper nodeLogMapper;
    private final AiWorkflowWaitMapper waitMapper;
    private final AiAgentWorkflowBindingMapper bindingMapper;
    private final AiWorkflowNodeHandlerRegistry handlerRegistry;
    private final org.dromara.ai.workflow.AiConversationRuleMatcher ruleMatcher;
    private AiDialogueUnderstandingService dialogueUnderstanding;
    private org.springframework.context.ApplicationEventPublisher eventPublisher;

    @Override
    public void setApplicationEventPublisher(org.springframework.context.ApplicationEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    @org.springframework.beans.factory.annotation.Autowired
    void setDialogueUnderstanding(AiDialogueUnderstandingService dialogueUnderstanding) {
        this.dialogueUnderstanding = dialogueUnderstanding;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AiWorkflowTestExecutionResponse startTest(Long workflowId, AiWorkflowTestStartRequest request) {
        return startTest(workflowId, request, null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AiWorkflowTestExecutionResponse startSubflowPreview(Long workflowId, String definitionHash, AiWorkflowTestStartRequest request) {
        if (definitionHash == null || definitionHash.isBlank()) throw new ServiceException("缺少子流程草稿版本校验");
        return startTest(workflowId, request, definitionHash);
    }

    private AiWorkflowTestExecutionResponse startTest(Long workflowId, AiWorkflowTestStartRequest request, String definitionHash) {
        AiWorkflow workflow = workflowMapper.selectById(workflowId);
        if (workflow == null) throw new ServiceException("AI 编排不存在");
        AiWorkflowVersion version = versionMapper.selectOne(new LambdaQueryWrapper<AiWorkflowVersion>()
            .eq(AiWorkflowVersion::getWorkflowId, workflowId)
            .eq(AiWorkflowVersion::getStatus, "DRAFT")
            .orderByDesc(AiWorkflowVersion::getVersionNo).last("limit 1"));
        if (version == null) throw new ServiceException("AI 编排没有可测试的草稿版本");
        if (definitionHash != null && (!SubflowReturnNodeHandler.SCENE.equals(workflow.getSceneType())
            || !definitionHash.equals(KnowledgeTextUtils.sha256(version.getDefinitionJson())))) {
            throw new ServiceException("业务子流程草稿已变更，请重新测试");
        }
        return startSubflowOrTestExecution(workflow, version, request, null, null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AiWorkflowTestExecutionResponse startBoundSubflowPreview(Long workflowId, Long versionId, AiWorkflowTestStartRequest request,
                                                                    AiBusinessCapabilitySnapshot capability) {
        return startBoundSubflow(workflowId, versionId, request, capability, null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AiWorkflowTestExecutionResponse startVoiceSubflow(Long workflowId, Long versionId, AiWorkflowTestStartRequest request,
                                                             AiBusinessCapabilitySnapshot capability, String businessCallId) {
        if (businessCallId == null || businessCallId.isBlank()) throw new ServiceException("业务子流程缺少通话标识");
        return startBoundSubflow(workflowId, versionId, request, capability, businessCallId);
    }

    private AiWorkflowTestExecutionResponse startBoundSubflow(Long workflowId, Long versionId, AiWorkflowTestStartRequest request,
                                                               AiBusinessCapabilitySnapshot capability, String businessCallId) {
        var workflow = workflowMapper.selectById(workflowId);
        var version = requireVersion(versionId);
        if (workflow == null || !Boolean.TRUE.equals(workflow.getEnabled()) || !SubflowReturnNodeHandler.SCENE.equals(workflow.getSceneType())
            || !AiAgentBusinessCapabilityService.isPublishedSnapshot(version, workflowId) || capability == null) {
            throw new ServiceException("当前绑定的已发布业务子流程不可用");
        }
        return startSubflowOrTestExecution(workflow, version, request, capability, businessCallId);
    }

    @Override
    public AiBusinessCapabilitySnapshot boundSubflowPreviewSnapshot(String executionId) {
        var execution = requireExecution(executionId);
        return "TEST".equals(execution.getChannelType()) ? readContext(execution.getContextJson()).capabilitySnapshot : null;
    }

    @Override
    public AiBusinessCapabilitySnapshot voiceSubflowSnapshot(String executionId) {
        var execution = requireExecution(executionId);
        return SubflowReturnNodeHandler.VOICE_CHANNEL.equals(execution.getChannelType())
            ? readContext(execution.getContextJson()).capabilitySnapshot : null;
    }

    private AiWorkflowTestExecutionResponse startSubflowOrTestExecution(AiWorkflow workflow, AiWorkflowVersion version,
            AiWorkflowTestStartRequest request, AiBusinessCapabilitySnapshot capability, String businessCallId) {
        JsonNode definition = definition(version);
        String startNodeId = findStartNode(definition);
        if (SubflowReturnNodeHandler.SCENE.equals(workflow.getSceneType())) {
            for (JsonNode node : definition.path("nodes")) {
                if (!SubflowReturnNodeHandler.SUPPORTED_NODES.contains(node.path("type").asText())) {
                    throw new ServiceException("业务子流程包含暂不支持的节点");
                }
            }
        }
        RuntimeContext context = new RuntimeContext();
        context.capabilitySnapshot = capability;
        context.variables.putAll(request.getVariables() == null ? Map.of() : request.getVariables());
        context.variables.remove(SubflowReturnNodeHandler.RESULT_KEY);
        context.variables.put("workflow.testMode", businessCallId == null);
        context.variables.putIfAbsent("workflow.clarifyCount", 0);

        LocalDateTime now = LocalDateTime.now();
        AiWorkflowExecution execution = new AiWorkflowExecution();
        execution.setExecutionId(UUID.randomUUID().toString());
        execution.setWorkflowId(workflow.getId());
        execution.setWorkflowVersionId(version.getId());
        execution.setAiAgentId(request.getAgentId());
        execution.setChannelType(businessCallId == null ? "TEST" : SubflowReturnNodeHandler.VOICE_CHANNEL);
        execution.setBusinessCallId(businessCallId);
        execution.setStatus("RUNNING");
        execution.setCurrentNodeId(startNodeId);
        execution.setContextJson(writeContext(context));
        execution.setTurnNo(0);
        execution.setTotalNodeCount(0);
        execution.setStartedAt(now);
        execution.setLastActiveAt(now);
        execution.setLockVersion(0);
        executionMapper.insert(execution);
        run(execution, version, definition, context);
        return response(execution, version, context);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AiWorkflowTestExecutionResponse input(String executionId, AiWorkflowTestInputRequest request) {
        AiWorkflowExecution execution = requireExecution(executionId);
        if (SubflowReturnNodeHandler.VOICE_CHANNEL.equals(execution.getChannelType())) {
            throw new ServiceException("电话业务子流程不接受测试台输入");
        }
        AiWorkflowVersion version = requireVersion(execution.getWorkflowVersionId());
        RuntimeContext context = readContext(execution.getContextJson());
        if (request.getInputId().equals(execution.getLastInputId())) return response(execution, version, context);
        if (SpokenDigitCapture.STATUS.equals(execution.getStatus()) && "TEST".equals(execution.getChannelType())) {
            return spokenDigits(execution, version, context, request);
        }
        if (SubflowReturnNodeHandler.WAIT_STATUS.equals(execution.getStatus())) {
            resumeSubflowTest(execution, version, context, request, null);
            return response(execution, version, context);
        }
        if (request.getWaitingToken() != null) throw new ServiceException("子流程补参令牌已失效");
        if ("WAITING_DTMF".equals(execution.getStatus()) && "TEST".equals(execution.getChannelType())) {
            boolean timeout = "SILENCE".equals(request.getSignal());
            if (!timeout && request.getSignal() != null) throw new ServiceException("当前只等待模拟按键或超时");
            execution.setLastInputId(request.getInputId());
            resumeDigits(execution, version, context, timeout ? null : request.getText(), timeout);
            return response(execution, version, context);
        }
        if ("PLAYBACK_COMPLETED".equals(request.getSignal()) && "WAITING_TTS".equals(execution.getStatus())) {
            execution.setLastInputId(request.getInputId());
            updateExecution(execution);
            voiceTtsCompleted(executionId);
            return execution(executionId);
        }
        if ("SILENCE".equals(request.getSignal())) {
            signal(execution, version, context, request.getInputId(), "SILENCE");
            return response(execution, version, context);
        }
        if ("INTERRUPT".equals(request.getSignal()) && "WAITING_TTS".equals(execution.getStatus())) {
            voiceInput(executionId, request.getInputId(), request.getText());
            return execution(executionId);
        }
        if (request.getSignal() != null && !request.getSignal().isBlank()) throw new ServiceException("不支持的测试事件");
        if (request.getText() == null || request.getText().isBlank()) throw new ServiceException("客户输入不能为空");
        resumeInput(execution, version, context, request.getInputId(), request.getText());
        return response(execution, version, context);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AiWorkflowTestExecutionResponse resumeSubflowPreview(String executionId, AiWorkflowTestInputRequest request, Map<String, Object> values) {
        var execution = requireExecution(executionId);
        var version = requireVersion(execution.getWorkflowVersionId());
        var context = readContext(execution.getContextJson());
        if (!request.getInputId().equals(execution.getLastInputId())) {
            resumeSubflowTest(execution, version, context, request, values);
        }
        return response(execution, version, context);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AiWorkflowTestExecutionResponse clarifySubflowPreview(String executionId, String inputId, String waitingToken) {
        var execution = requireExecution(executionId);
        var version = requireVersion(execution.getWorkflowVersionId());
        var context = readContext(execution.getContextJson());
        requireSubflowWait(execution, waitingToken, LocalDateTime.now());
        if (!inputId.equals(execution.getLastInputId())) {
            execution.setLastInputId(inputId);
            execution.setTurnNo(execution.getTurnNo() + 1);
            if (++context.subflowClarifications >= 2) {
                claimSubflowWait(execution, waitingToken, "CANCELLED");
                context.variables.remove(SubflowReturnNodeHandler.RESULT_KEY);
                finish(execution, "TERMINATED");
            }
            persist(execution, context);
        }
        return response(execution, version, context);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AiWorkflowTestExecutionResponse cancelSubflowPreview(String executionId, String waitingToken) {
        var execution = requireExecution(executionId);
        var version = requireVersion(execution.getWorkflowVersionId());
        var context = readContext(execution.getContextJson());
        claimSubflowWait(execution, waitingToken, "CANCELLED");
        context.variables.remove(SubflowReturnNodeHandler.RESULT_KEY);
        finish(execution, "TERMINATED");
        persist(execution, context);
        return response(execution, version, context);
    }

    private void resumeSubflowTest(AiWorkflowExecution execution, AiWorkflowVersion version, RuntimeContext context,
                                   AiWorkflowTestInputRequest request, Map<String, Object> values) {
        if (!isSubflowChannel(execution) || request.getSignal() != null
            || (values == null && (request.getText() == null || request.getText().isBlank()))) {
            throw new ServiceException("请输入缺失参数的有效值");
        }
        if (!KnowledgeTextUtils.sha256(version.getDefinitionJson()).equals(context.subflowDefinitionHash)) {
            throw new ServiceException("子流程草稿已变更，请重新开始测试");
        }
        JsonNode definition = definition(version);
        JsonNode config = findNode(definition, execution.getCurrentNodeId()).path("config");
        Map<String, Object> supplied = values == null ? Map.of(config.path("missingField").asText(), request.getText().trim()) : values;
        if (supplied.isEmpty() || !SubflowReturnNodeHandler.inputFields(config).containsAll(supplied.keySet())
            || supplied.values().stream().anyMatch(value -> !(value instanceof String text) || text.isBlank())) {
            throw new ServiceException("请输入本步骤允许补充的参数");
        }
        claimSubflowWait(execution, request.getWaitingToken(), "RESUMED");
        context.variables.remove(SubflowReturnNodeHandler.RESULT_KEY);
        context.variables.putAll(supplied);
        execution.setLastInputId(request.getInputId());
        execution.setTurnNo(execution.getTurnNo() + 1);
        execution.setCurrentNodeId(config.path("resumeNodeId").asText());
        execution.setStatus("RUNNING");
        run(execution, version, definition, context);
    }

    private void claimSubflowWait(AiWorkflowExecution execution, String token, String status) {
        var now = LocalDateTime.now();
        AiWorkflowWait wait = requireSubflowWait(execution, token, now);
        int claimed = waitMapper.update(null, new LambdaUpdateWrapper<AiWorkflowWait>()
            .eq(AiWorkflowWait::getId, wait.getId()).eq(AiWorkflowWait::getStatus, "WAITING")
            .eq(AiWorkflowWait::getWaitToken, token).gt(AiWorkflowWait::getExpiresAt, now)
            .set(AiWorkflowWait::getStatus, status).set(AiWorkflowWait::getResumedAt, now));
        if (claimed != 1) throw new ServiceException("子流程补参令牌已被使用");
    }

    private AiWorkflowWait requireSubflowWait(AiWorkflowExecution execution, String token, LocalDateTime now) {
        AiWorkflowWait wait = activeWait(execution.getExecutionId());
        if (!isSubflowChannel(execution) || !SubflowReturnNodeHandler.WAIT_STATUS.equals(execution.getStatus())
            || wait == null || !SubflowReturnNodeHandler.WAIT_TYPE.equals(wait.getWaitType())
            || !java.util.Objects.equals(wait.getNodeId(), execution.getCurrentNodeId()) || token == null
            || !token.equals(wait.getWaitToken()) || wait.getExpiresAt() == null || !wait.getExpiresAt().isAfter(now)) {
            throw new ServiceException("子流程补参令牌已失效，请重新开始测试");
        }
        return wait;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Optional<AiWorkflowVoiceExecutionResponse> startVoice(Long agentId, String businessCallId, String sceneType,
                                                                 Map<String, Object> variables) {
        AiAgentWorkflowBinding binding = bindingMapper.selectOne(new LambdaQueryWrapper<AiAgentWorkflowBinding>()
            .eq(AiAgentWorkflowBinding::getAiAgentId, agentId)
            .eq(AiAgentWorkflowBinding::getSceneType, sceneType)
            .eq(AiAgentWorkflowBinding::getEnabled, true)
            .last("limit 1"));
        if (binding == null) return Optional.empty();
        AiWorkflow workflow = workflowMapper.selectById(binding.getWorkflowId());
        if (workflow == null || !Boolean.TRUE.equals(workflow.getEnabled())) return Optional.empty();
        AiWorkflowVersion version = requireVersion(binding.getWorkflowVersionId());
        if (!Set.of("PUBLISHED", "ARCHIVED").contains(version.getStatus())) {
            throw new ServiceException("AI 助手绑定的工作流版本未发布");
        }
        JsonNode definition = definition(version);
        RuntimeContext context = new RuntimeContext();
        context.variables.putAll(variables == null ? Map.of() : variables);
        context.variables.put("workflow.sceneType", sceneType);
        context.variables.putIfAbsent("workflow.clarifyCount", 0);

        LocalDateTime now = LocalDateTime.now();
        AiWorkflowExecution execution = new AiWorkflowExecution();
        execution.setExecutionId(UUID.randomUUID().toString());
        execution.setWorkflowId(binding.getWorkflowId());
        execution.setWorkflowVersionId(version.getId());
        execution.setAiAgentId(agentId);
        execution.setBusinessCallId(businessCallId);
        execution.setChannelType(sceneType);
        execution.setStatus("RUNNING");
        execution.setCurrentNodeId(findStartNode(definition));
        execution.setContextJson(writeContext(context));
        execution.setTurnNo(0);
        execution.setTotalNodeCount(0);
        execution.setStartedAt(now);
        execution.setLastActiveAt(now);
        execution.setLockVersion(0);
        executionMapper.insert(execution);
        run(execution, version, definition, context);
        return Optional.of(voiceResponse(execution, context));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AiWorkflowVoiceExecutionResponse voiceInput(String executionId, String inputId, String text) {
        AiWorkflowExecution execution = requireExecution(executionId);
        AiWorkflowVersion version = requireVersion(execution.getWorkflowVersionId());
        RuntimeContext context = readContext(execution.getContextJson());
        if (inputId.equals(execution.getLastInputId())) return voiceResponse(execution, context);
        if (isTerminal(execution.getStatus())) return voiceResponse(execution, context);
        if ("WAITING_DTMF".equals(execution.getStatus())) return voiceResponse(execution, context);
        if (text == null || text.isBlank()) throw new ServiceException("客户输入不能为空");
        if ("WAITING_TTS".equals(execution.getStatus())) {
            if (context.disclosureNodeId != null) {
                if ("DISABLED".equals(context.playbackConfig.getOrDefault("disclosureBargeInMode", "DISABLED"))) return voiceResponse(execution, context);
                resumeWait(executionId, "TTS", "INTERRUPTED");
                context.variables.put("workflow.disclosure." + context.disclosureNodeId, "INTERRUPTED");
                execution.setLastInputId(inputId);
                execution.setTurnNo(execution.getTurnNo() + 1);
                context.lastInput = text.trim();
                JsonNode node = findNode(definition(version), context.disclosureNodeId);
                if (!applyRule(execution, version, node, context, null, text)) replayDisclosure(execution, node, context, text);
                persist(execution, context);
                return voiceResponse(execution, context);
            }
            resumeWait(executionId, "TTS", "INTERRUPTED");
            String afterTtsActionType = context.afterTtsActionType;
            String afterTtsActionTarget = context.afterTtsActionTarget;
            clearPendingAction(context);
            if (afterTtsActionType != null && !afterTtsActionType.isBlank()) {
                completeDirectAction(execution, context, afterTtsActionType, afterTtsActionTarget);
                execution.setContextJson(writeContext(context));
                updateExecution(execution);
                return voiceResponse(execution, context);
            } else if (context.resumeSameNode) {
                execution.setStatus("WAITING_INPUT");
                createWait(execution, findNode(definition(version), execution.getCurrentNodeId()), "INPUT", 15);
            } else {
                execution.setStatus("RUNNING");
                run(execution, version, definition(version), context);
            }
            if (!"WAITING_INPUT".equals(execution.getStatus())) return voiceResponse(execution, context);
        }
        resumeInput(execution, version, context, inputId, text);
        return voiceResponse(execution, context);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AiWorkflowVoiceExecutionResponse voiceDigits(String executionId, String waitingToken, String digits) {
        AiWorkflowExecution execution = requireExecution(executionId);
        if (!"WAITING_DTMF".equals(execution.getStatus())) return null;
        AiWorkflowWait wait = activeWait(executionId);
        if (wait == null || !"DTMF".equals(wait.getWaitType()) || !wait.getWaitToken().equals(waitingToken)) return null;
        AiWorkflowVersion version = requireVersion(execution.getWorkflowVersionId());
        RuntimeContext context = readContext(execution.getContextJson());
        resumeDigits(execution, version, context, digits, digits == null);
        return voiceResponse(execution, context);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AiWorkflowTestExecutionResponse boundSubflowDigits(String executionId, String waitingToken, String digits) {
        var execution = requireExecution(executionId);
        if (!SubflowReturnNodeHandler.VOICE_CHANNEL.equals(execution.getChannelType())
            || !"WAITING_DTMF".equals(execution.getStatus())) return null;
        var context = readContext(execution.getContextJson());
        if (context.capabilitySnapshot == null) return null;
        var wait = activeWait(executionId);
        if (wait == null || !"DTMF".equals(wait.getWaitType()) || !wait.getWaitToken().equals(waitingToken)) return null;
        var version = requireVersion(execution.getWorkflowVersionId());
        resumeDigits(execution, version, context, digits, digits == null);
        return response(execution, version, context);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AiWorkflowTestExecutionResponse voiceSubflowSpokenInput(String executionId, AiWorkflowTestInputRequest request) {
        var execution = requireExecution(executionId);
        if (!SubflowReturnNodeHandler.VOICE_CHANNEL.equals(execution.getChannelType())
            || !SpokenDigitCapture.STATUS.equals(execution.getStatus())) {
            throw new ServiceException("电话业务子流程未等待语音报号");
        }
        var version = requireVersion(execution.getWorkflowVersionId());
        var context = readContext(execution.getContextJson());
        return request.getInputId().equals(execution.getLastInputId()) ? response(execution, version, context)
            : spokenDigits(execution, version, context, request);
    }

    private static boolean isSubflowChannel(AiWorkflowExecution execution) {
        return Set.of("TEST", SubflowReturnNodeHandler.VOICE_CHANNEL).contains(execution.getChannelType());
    }

    private AiWorkflowTestExecutionResponse spokenDigits(AiWorkflowExecution execution, AiWorkflowVersion version,
                                                          RuntimeContext context, AiWorkflowTestInputRequest request) {
        var wait = activeWait(execution.getExecutionId());
        if (wait == null || !SpokenDigitCapture.TYPE.equals(wait.getWaitType())
            || request.getWaitingToken() == null || !request.getWaitingToken().equals(wait.getWaitToken())) {
            throw new ServiceException("语音数字采集已失效");
        }
        var definition = definition(version);
        var node = findNode(definition, execution.getCurrentNodeId());
        var nodeConfig = node.path("config");
        var config = DtmfCaptureNodeHandler.config(nodeConfig);
        var outcome = wait.getExpiresAt().isAfter(LocalDateTime.now())
            ? SpokenDigitCapture.accept(context.spokenDigits, config.digitCount(), request.getText(),
                SpokenDigitCapture.confirmationTemplate(nodeConfig), SpokenDigitCapture.extraConfirmations(nodeConfig),
                utterance -> nodeConfig.path("aiConfirmationEnabled").asBoolean(false)
                    && confirmSpokenDigits(execution, utterance))
            : new SpokenDigitCapture.Result(context.spokenDigits, "TIMEOUT", null, null);
        execution.setLastInputId(request.getInputId());
        execution.setTurnNo(execution.getTurnNo() + 1);
        execution.setLastActiveAt(LocalDateTime.now());
        if (outcome.branch() == null) {
            context.spokenDigits = outcome.state();
            context.spokenDigitPrompt = outcome.prompt();
            context.outputMessages.add(outcome.prompt());
            persist(execution, context);
        } else {
            boolean success = "SUCCESS".equals(outcome.branch());
            resumeWait(execution.getExecutionId(), SpokenDigitCapture.TYPE, success ? "RESUMED" : "EXPIRED");
            if (success) context.variables.put(config.outputVariable(), outcome.digits());
            context.spokenDigits = null;
            context.spokenDigitPrompt = null;
            logNode(execution, node, AiWorkflowNodeResult.continueWith(outcome.branch()), null, LocalDateTime.now(), null);
            execution.setCurrentNodeId(nextNodeId(definition, execution.getCurrentNodeId(), outcome.branch()));
            execution.setStatus("RUNNING");
            run(execution, version, definition, context);
        }
        return response(execution, version, context);
    }

    private boolean confirmSpokenDigits(AiWorkflowExecution execution, String utterance) {
        if (dialogueUnderstanding == null || execution.getAiAgentId() == null) return false;
        long started = System.nanoTime();
        try {
            var decision = dialogueUnderstanding.classify(execution.getAiAgentId(),
                "只判断客户是否明确确认刚刚复述的整串数字。可理解口语、方言转写或夹杂噪声的表达，但仅有应声、"
                    + "疑问、否定、改号、背景语音或不能确认客户本人意图时不算确认。不要猜测或改写数字。",
                "我刚才复述的整串数字，您确认正确吗？", utterance);
            boolean confirmed = SpokenDigitCapture.explicitlyConfirmed(utterance, decision);
            log.info("语音数字采集 AI 确认，executionId={}，accepted={}，costMs={}",
                execution.getExecutionId(), confirmed, (System.nanoTime() - started) / 1_000_000);
            return confirmed;
        } catch (RuntimeException exception) {
            log.warn("语音数字采集 AI 确认不可用，executionId={}，errorType={}",
                execution.getExecutionId(), exception.getClass().getSimpleName());
            return false;
        }
    }

    private void resumeDigits(AiWorkflowExecution execution, AiWorkflowVersion version, RuntimeContext context,
                              String digits, boolean timeout) {
        JsonNode definition = definition(version);
        JsonNode node = findNode(definition, execution.getCurrentNodeId());
        var config = DtmfCaptureNodeHandler.config(node.path("config"));
        if (!timeout && !config.accepts(digits)) throw new ServiceException("请输入 " + config.digitCount() + " 位数字");
        resumeWait(execution.getExecutionId(), "DTMF", timeout ? "EXPIRED" : "RESUMED");
        clearPendingAction(context);
        context.digitConfig = null;
        if (timeout) context.variables.remove(config.outputVariable());
        else context.variables.put(config.outputVariable(), digits);
        String branch = timeout ? "TIMEOUT" : "SUCCESS";
        logNode(execution, node, new AiWorkflowNodeResult("CONTINUE", branch,
            timeout ? "按键采集超时" : "按键采集成功", null, Map.of()), null, LocalDateTime.now(), null);
        execution.setCurrentNodeId(nextNodeId(definition, execution.getCurrentNodeId(), branch));
        execution.setStatus("RUNNING");
        run(execution, version, definition, context);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AiWorkflowVoiceExecutionResponse voiceTtsCompleted(String executionId) {
        AiWorkflowExecution execution = requireExecution(executionId);
        RuntimeContext context = readContext(execution.getContextJson());
        if (!"WAITING_TTS".equals(execution.getStatus())) return voiceResponse(execution, context);
        resumeWait(executionId, "TTS", "RESUMED");
        if (context.disclosureNodeId != null) {
            context.variables.put("workflow.disclosure." + context.disclosureNodeId,
                "TEST".equals(execution.getChannelType()) ? "SIMULATED_COMPLETED" : "PLAYBACK_COMPLETED");
            context.disclosureNodeId = null;
            context.disclosureText = null;
        }
        String afterTtsActionType = context.afterTtsActionType;
        String afterTtsActionTarget = context.afterTtsActionTarget;
        clearPendingAction(context);
        AiWorkflowVersion version = requireVersion(execution.getWorkflowVersionId());
        if (afterTtsActionType != null && !afterTtsActionType.isBlank()) {
            completeDirectAction(execution, context, afterTtsActionType, afterTtsActionTarget);
            execution.setContextJson(writeContext(context));
            updateExecution(execution);
        } else if (context.resumeSameNode) {
            execution.setStatus("WAITING_INPUT");
            context.pendingActionType = "WAIT_INPUT";
            createWait(execution, findNode(definition(version), execution.getCurrentNodeId()), "INPUT", 15);
            execution.setContextJson(writeContext(context));
            updateExecution(execution);
        } else {
            execution.setStatus("RUNNING");
            run(execution, version, definition(version), context);
        }
        return voiceResponse(execution, context);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AiWorkflowVoiceExecutionResponse voiceSignal(String executionId, String inputId, String event) {
        AiWorkflowExecution execution = requireExecution(executionId);
        RuntimeContext context = readContext(execution.getContextJson());
        AiWorkflowVersion version = requireVersion(execution.getWorkflowVersionId());
        if (!isTerminal(execution.getStatus()) && AiWorkflowConversationRules.match(AiWorkflowConversationRules.effective(definition(version),
            findNode(definition(version), execution.getCurrentNodeId())), event, null) == null) return null;
        signal(execution, version, context, inputId, event);
        return voiceResponse(execution, context);
    }

    private void signal(AiWorkflowExecution execution, AiWorkflowVersion version, RuntimeContext context, String inputId, String event) {
        if (!"SILENCE".equals(event)) throw new ServiceException("不支持的语音事件");
        if (!"WAITING_INPUT".equals(execution.getStatus()) || inputId.equals(execution.getLastInputId())) return;
        JsonNode node = findNode(definition(version), execution.getCurrentNodeId());
        JsonNode rules = AiWorkflowConversationRules.effective(definition(version), node);
        if (AiWorkflowConversationRules.match(rules, event, null) == null) return;
        resumeWait(execution.getExecutionId(), "INPUT", "RESUMED");
        execution.setLastInputId(inputId);
        execution.setTurnNo(execution.getTurnNo() + 1);
        applyRule(execution, version, node, context, event, "");
        persist(execution, context);
    }

    @Override
    public AiWorkflowTestExecutionResponse execution(String executionId) {
        AiWorkflowExecution execution = requireExecution(executionId);
        return response(execution, requireVersion(execution.getWorkflowVersionId()), readContext(execution.getContextJson()));
    }

    @Override
    public AiWorkflowTestExecutionResponse testExecution(String executionId) {
        var execution = requireTestExecution(executionId);
        return response(execution, requireVersion(execution.getWorkflowVersionId()), readContext(execution.getContextJson()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void terminateTest(String executionId) {
        terminate(requireTestExecution(executionId), "用户结束测试");
    }

    private AiWorkflowExecution requireTestExecution(String executionId) {
        var execution = requireExecution(executionId);
        if (!"TEST".equals(execution.getChannelType())) throw new ServiceException("不是网页测试执行");
        return execution;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void terminate(String executionId, String reason) {
        terminate(requireExecution(executionId), reason);
    }

    private void terminate(AiWorkflowExecution execution, String reason) {
        String executionId = execution.getExecutionId();
        if (isTerminal(execution.getStatus())) return;
        execution.setStatus("TERMINATED");
        RuntimeContext context = readContext(execution.getContextJson());
        if (context.disclosureNodeId != null) {
            context.variables.put("workflow.disclosure." + context.disclosureNodeId, "ABORTED");
            execution.setContextJson(writeContext(context));
        }
        execution.setFailureMessage(trim(reason, 1000));
        execution.setEndedAt(LocalDateTime.now());
        execution.setLastActiveAt(LocalDateTime.now());
        persist(execution, context);
        AiWorkflowWait wait = activeWait(executionId);
        if (wait != null) {
            wait.setStatus("CANCELLED");
            wait.setResumedAt(LocalDateTime.now());
            waitMapper.updateById(wait);
        }
    }

    private void run(AiWorkflowExecution execution, AiWorkflowVersion version, JsonNode definition, RuntimeContext context) {
        int steps = 0;
        while ("RUNNING".equals(execution.getStatus())) {
            if (++steps > MAX_NODES_PER_RESUME || execution.getTotalNodeCount() >= MAX_NODES_PER_EXECUTION) {
                fail(execution, "EXECUTION_LIMIT", "工作流执行节点数超过安全限制");
                break;
            }
            JsonNode node = findNode(definition, execution.getCurrentNodeId());
            String nodeType = node.path("type").asText();
            LocalDateTime startedAt = LocalDateTime.now();
            AiWorkflowNodeResult result;
            try {
                result = handlerRegistry.require(nodeType).execute(new AiWorkflowNodeContext(
                    node, context.variables, context.lastInput, execution.getAiAgentId(), execution.getChannelType(),
                    workflowSettings(definition), execution.getBusinessCallId()));
                context.variables.putAll(result.variableUpdates());
                if (isVoiceChannel(execution.getChannelType())) {
                    if ("TICKET_DRAFT_PREPARE".equals(nodeType)) context.ticketDraftConfig = node.path("config");
                    if ("TICKET_CREATE".equals(nodeType)) {
                        context.ticketDraftConfig = Boolean.TRUE.equals(result.variableUpdates().get("ticket.created"))
                            ? null : node.path("config");
                    }
                }
                if ("DIALOGUE_STEP".equals(nodeType) && context.lastInput != null) {
                    Object decision = result.variableUpdates().get("workflow.dialogue." + node.path("id").asText() + ".decision");
                    String event = "OUT_OF_SCOPE".equals(decision) ? "OUT_OF_SCOPE" : "UNCLEAR".equals(decision) ? "INVALID" : null;
                    if (decision != null && Set.of("EXACT", "KEYWORD", "INTENT", "SELECT", "CONFIRM", "DECLINE", "QUESTION").contains(decision)) {
                        context.variables.put("workflow.rules." + node.path("id").asText() + ".INVALID.count", 0);
                        context.variables.put("workflow.rules." + node.path("id").asText() + ".OUT_OF_SCOPE.count", 0);
                    }
                    if (event != null && applyRule(execution, version, node, context, event, context.lastInput)) {
                        persist(execution, context);
                        return;
                    }
                }
                if (Set.of("SPEAK", "SPEAK_RETRY", "SPEAK_ACTION").contains(result.status()) && result.output() != null) {
                    context.outputMessages.add(result.output());
                    context.variables.put("workflow.ruleQuestion", result.output());
                }
                Long traceId = logNode(execution, node, result, context.lastInput, startedAt, null);
                if ("TEST".equals(execution.getChannelType()) && traceId != null && result.ticketPreview() != null) {
                    context.ticketPreviews.put(traceId.toString(), result.ticketPreview());
                }
            } catch (Exception exception) {
                logNode(execution, node, null, context.lastInput, startedAt, exception);
                fail(execution, "NODE_EXECUTION_FAILED", exception.getMessage());
                break;
            }
            execution.setTotalNodeCount(execution.getTotalNodeCount() + 1);
            execution.setLastActiveAt(LocalDateTime.now());
            if (Set.of("SPEAK", "SPEAK_RETRY", "SPEAK_ACTION", "STREAM_AI", "STREAM_AI_RETRY").contains(result.status())) {
                context.playbackNodeId = node.path("id").asText();
                context.playbackConfig = OBJECT_MAPPER.convertValue(node.path("config"), Map.class);
            }
            switch (result.status()) {
                case "CONTINUE" -> execution.setCurrentNodeId(nextNodeId(definition, node.path("id").asText(), result.branchValue()));
                case "SPEAK" -> {
                    execution.setCurrentNodeId(nextNodeId(definition, node.path("id").asText(), result.branchValue()));
                    boolean required = node.path("config").path("requiredDisclosure").asBoolean(false);
                    if (required) {
                        context.disclosureNodeId = node.path("id").asText();
                        context.disclosureText = result.output();
                        context.disclosureInterruptions = 0;
                        context.variables.put("workflow.disclosure." + context.disclosureNodeId, "PENDING");
                    }
                    if (required || !"TEST".equals(execution.getChannelType())) {
                        context.pendingActionType = "SPEAK";
                        context.pendingActionText = result.output();
                        execution.setStatus("WAITING_TTS");
                        createWait(execution, node, "TTS", 120);
                    }
                }
                case "SPEAK_RETRY" -> waitForRetryInput(execution, node, context, result.output(), false);
                case "SPEAK_ACTION" -> speakThenAction(execution, node, context, result);
                case "PLAY_MEDIA" -> {
                    execution.setCurrentNodeId(nextNodeId(definition, node.path("id").asText(), result.branchValue()));
                    if (!"TEST".equals(execution.getChannelType())) {
                        context.pendingActionType = "PLAY_MEDIA";
                        context.pendingActionTarget = result.output();
                        execution.setStatus("WAITING_TTS");
                        createWait(execution, node, "MEDIA", 120);
                    }
                }
                case "STREAM_AI" -> {
                    execution.setCurrentNodeId(nextNodeId(definition, node.path("id").asText(), result.branchValue()));
                    if ("TEST".equals(execution.getChannelType())) {
                        fail(execution, "INVALID_NODE_RESULT", "测试流程不能返回流式语音动作");
                        break;
                    }
                    context.pendingActionType = "STREAM_AI";
                    context.pendingActionText = result.output();
                    context.pendingActionTarget = result.waitType();
                    execution.setStatus("WAITING_TTS");
                    createWait(execution, node, "TTS", 120);
                }
                case "STREAM_AI_RETRY" -> waitForRetryInput(execution, node, context, result.output(), true);
                case "WAIT_INPUT" -> {
                    execution.setStatus("WAITING_INPUT");
                    context.pendingActionType = "WAIT_INPUT";
                    long timeout = "TEST".equals(execution.getChannelType())
                        ? 3600 : node.path("config").path("timeoutSeconds").asLong(15);
                    createWait(execution, node, "INPUT", timeout);
                }
                case DtmfCaptureNodeHandler.TYPE -> {
                    context.digitConfig = DtmfCaptureNodeHandler.config(node.path("config"));
                    context.variables.remove(context.digitConfig.outputVariable());
                    context.pendingActionType = DtmfCaptureNodeHandler.TYPE;
                    execution.setStatus("WAITING_DTMF");
                    createWait(execution, node, "DTMF", "TEST".equals(execution.getChannelType())
                        ? 3600 : context.digitConfig.timeoutSeconds());
                }
                case SpokenDigitCapture.TYPE -> {
                    var config = DtmfCaptureNodeHandler.config(node.path("config"));
                    context.variables.remove(config.outputVariable());
                    context.spokenDigits = SpokenDigitCapture.State.empty();
                    context.spokenDigitPrompt = SpokenDigitCapture.firstPrompt(node.path("config"), config.digitCount());
                    context.outputMessages.add(context.spokenDigitPrompt);
                    execution.setStatus(SpokenDigitCapture.STATUS);
                    createWait(execution, node, SpokenDigitCapture.TYPE, 300);
                }
                case "WAIT_ASYNC" -> {
                    execution.setStatus("WAITING_ASYNC");
                    createWait(execution, node, result.waitType(), 120);
                }
                case SubflowReturnNodeHandler.WAIT_STATUS -> {
                    JsonNode config = node.path("config");
                    String resumeId = config.path("resumeNodeId").asText();
                    var inputs = SubflowReturnNodeHandler.inputFields(config);
                    var declaredText = java.util.stream.StreamSupport.stream(definition.path("variables").spliterator(), false)
                        .filter(variable -> "STRING".equals(variable.path("type").asText("STRING")))
                        .map(variable -> variable.path("key").asText()).collect(java.util.stream.Collectors.toSet());
                    boolean validTarget = java.util.stream.StreamSupport.stream(definition.path("nodes").spliterator(), false)
                        .anyMatch(candidate -> resumeId.equals(candidate.path("id").asText())
                            && SubflowReturnNodeHandler.RESUME_NODE_TYPES.contains(candidate.path("type").asText()));
                    if (inputs.size() > 5 || !declaredText.containsAll(inputs) || !validTarget || ++context.subflowWaitCount > 2) {
                        context.variables.remove(SubflowReturnNodeHandler.RESULT_KEY);
                        fail(execution, "INVALID_SUBFLOW_WAIT", "补参配置不正确或已达到两次补参上限");
                    } else {
                        execution.setStatus(SubflowReturnNodeHandler.WAIT_STATUS);
                        context.subflowClarifications = 0;
                        context.subflowDefinitionHash = KnowledgeTextUtils.sha256(version.getDefinitionJson());
                        createWait(execution, node, SubflowReturnNodeHandler.WAIT_TYPE, 300);
                    }
                }
                case "TRANSFERRED" -> {
                    context.pendingActionType = result.waitType() == null ? nodeType : result.waitType();
                    context.pendingActionTarget = result.output();
                    finish(execution, "TRANSFERRED");
                }
                case "HANGUP" -> {
                    context.pendingActionType = "HANGUP";
                    finish(execution, "COMPLETED");
                }
                case "COMPLETED" -> {
                    context.pendingActionType = "COMPLETED";
                    finish(execution, "COMPLETED");
                }
                case "DIRECT_ACTION" -> completeDirectAction(execution, context, result.waitType(), result.output());
                default -> fail(execution, "INVALID_NODE_RESULT", "节点返回了无效状态：" + result.status());
            }
        }
        persist(execution, context);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void voiceStreamCompleted(String executionId, AiChatTurnResult result) {
        AiWorkflowExecution execution = requireExecution(executionId);
        RuntimeContext context = readContext(execution.getContextJson());
        if (!"WAITING_TTS".equals(execution.getStatus()) || !"STREAM_AI".equals(context.pendingActionType)) {
            throw new ServiceException("当前工作流不在流式回答状态");
        }
        if (result.conversationId() != null) {
            context.variables.put("ai.conversationId", result.conversationId());
        }
        context.variables.put("ai.answerSource", result.sourceType());
        context.variables.put("ai.lastAnswer", result.answer());
        context.outputMessages.add(result.answer());
        if ("KNOWLEDGE_QUERY".equals(context.pendingActionTarget)) {
            Map<String, Object> retrieval = result.retrieval() == null ? Map.of() : result.retrieval();
            context.variables.put("knowledge.source", result.sourceType());
            context.variables.put("knowledge.answer", result.answer());
            copyVariable(retrieval, context.variables, "hit", "knowledge.hit");
            copyVariable(retrieval, context.variables, "score", "knowledge.score");
            copyVariable(retrieval, context.variables, "threshold", "knowledge.threshold");
            copyVariable(retrieval, context.variables, "hitCount", "knowledge.hitCount");
            copyVariable(retrieval, context.variables, "fallback", "knowledge.fallback");
            copyVariable(retrieval, context.variables, "reason", "knowledge.reason");
            copyVariable(retrieval, context.variables, "bestFaqScore", "knowledge.bestFaqScore");
            copyVariable(retrieval, context.variables, "faqThreshold", "knowledge.faqThreshold");
            copyVariable(retrieval, context.variables, "bestDocumentScore", "knowledge.bestDocumentScore");
            copyVariable(retrieval, context.variables, "documentThreshold", "knowledge.documentThreshold");
        }
        execution.setContextJson(writeContext(context));
        execution.setLastActiveAt(LocalDateTime.now());
        updateExecution(execution);
    }

    private void copyVariable(Map<String, Object> source, Map<String, Object> target,
                              String sourceKey, String targetKey) {
        if (source.containsKey(sourceKey) && source.get(sourceKey) != null) {
            target.put(targetKey, source.get(sourceKey));
        }
    }

    private void resumeInput(AiWorkflowExecution execution, AiWorkflowVersion version, RuntimeContext context,
                             String inputId, String text) {
        if (!"WAITING_INPUT".equals(execution.getStatus())) throw new ServiceException("当前工作流不在等待客户输入状态");
        AiWorkflowWait wait = activeWait(execution.getExecutionId());
        if (wait == null || !"INPUT".equals(wait.getWaitType())) throw new ServiceException("工作流输入等待令牌不存在或已失效");
        LocalDateTime now = LocalDateTime.now();
        if (wait.getExpiresAt() != null && wait.getExpiresAt().isBefore(now)) {
            if (!isVoiceChannel(execution.getChannelType())) {
                throw new ServiceException("等待客户输入已超时");
            }
            // 语音终端可能在等待窗口内已经开始说话，但最终 ASR 结果在窗口后才到达。
            // 执行仍处于 WAITING_INPUT 且令牌仍为 WAITING 时，接受这条有效语音，避免直接终止通话。
            log.warn("语音工作流收到迟到的有效输入，继续执行，executionId={}，waitId={}，overdueMs={}",
                execution.getExecutionId(), wait.getId(), Duration.between(wait.getExpiresAt(), now).toMillis());
        }
        wait.setStatus("RESUMED");
        wait.setResumedAt(LocalDateTime.now());
        waitMapper.updateById(wait);
        clearPendingAction(context);
        context.lastInput = text.trim();
        context.variables.put("conversation.currentInput", context.lastInput);
        execution.setLastInputId(inputId);
        execution.setTurnNo(execution.getTurnNo() + 1);
        JsonNode definition = definition(version);
        JsonNode waitingNode = findNode(definition, execution.getCurrentNodeId());
        if (applyRule(execution, version, waitingNode, context, null, text)) {
            persist(execution, context);
            return;
        }
        context.variables.put("workflow.rules." + waitingNode.path("id").asText() + ".SILENCE.count", 0);
        if (context.resumeSameNode) context.resumeSameNode = false;
        else execution.setCurrentNodeId(nextNodeId(definition, execution.getCurrentNodeId(), null));
        execution.setStatus("RUNNING");
        run(execution, version, definition, context);
    }

    private void persist(AiWorkflowExecution execution, RuntimeContext context) {
        execution.setContextJson(writeContext(context));
        execution.setLastActiveAt(LocalDateTime.now());
        updateExecution(execution);
        if (!isTerminal(execution.getStatus()) || !isVoiceChannel(execution.getChannelType()) || context.ticketDraftConfig == null
            || execution.getBusinessCallId() == null || execution.getAiAgentId() == null || eventPublisher == null) return;
        long templateId = context.ticketDraftConfig.path("templateId").asLong(0);
        JsonNode mappings = context.ticketDraftConfig.path("fieldMappings");
        if (templateId <= 0 || !mappings.isObject()) return;
        Map<String, Object> formData = new LinkedHashMap<>();
        mappings.fields().forEachRemaining(mapping -> {
            Object value = context.variables.get(mapping.getValue().asText());
            if (value != null && !(value instanceof String text && text.isBlank())
                && !(value instanceof java.util.Collection<?> items && items.isEmpty())) {
                formData.put(mapping.getKey(), value);
            }
        });
        if (!formData.isEmpty()) eventPublisher.publishEvent(
            new AiWorkflowTicketDraftEvent(execution.getBusinessCallId(), execution.getAiAgentId(), templateId, formData));
    }

    private void replayDisclosure(AiWorkflowExecution execution, JsonNode node, RuntimeContext context, String input) {
        String answer = "好的，我先把这段重要说明补充完整。";
        String mode = AiWorkflowAnswerPolicy.mode(node.path("config"), true);
        try {
            boolean acknowledgement = Set.of("你好", "您好", "嗯", "嗯你好", "嗯您好", "喂", "嗯嗯", "好", "好的", "我在听", "在听").contains(
                org.dromara.ai.workflow.handler.DialogueStepNodeHandler.normalize(input));
            if (acknowledgement) log.info("必要告知收到明确问候或附和，跳过知识检索和 Chat 模型，executionId={}，nodeId={}", execution.getExecutionId(), context.disclosureNodeId);
            if (!acknowledgement && !"OFF".equals(mode)) {
                var query = OBJECT_MAPPER.createObjectNode().put("id", "disclosure-question").put("type", "KNOWLEDGE_QUERY");
                query.putObject("config").put("queryTemplate", "{{conversation.currentInput}}").put("knowledgeOnly", "KNOWLEDGE_ONLY".equals(mode));
                var reply = handlerRegistry.require("KNOWLEDGE_QUERY").execute(new AiWorkflowNodeContext(query, Map.of("conversation.currentInput", input), input, execution.getAiAgentId(), "TEST"));
                Object source = reply.variableUpdates().get("ai.answerSource");
                if (("MODEL_FALLBACK".equals(mode) && "MODEL".equals(source) || Set.of("FAQ_EXACT", "FAQ_SEMANTIC", "DOCUMENT", "DOCUMENT_DIRECT").contains(source)
                    && Boolean.TRUE.equals(reply.variableUpdates().get("knowledge.hit")) && !Boolean.TRUE.equals(reply.variableUpdates().get("knowledge.fallback"))
                    ) && reply.output() != null && !reply.output().isBlank()) answer = reply.output();
            }
        } catch (Exception ignored) { /* No provider errors or unsupported answers are spoken. */ }
        context.disclosureInterruptions++;
        if (context.disclosureInterruptions >= node.path("config").path("disclosureMaxInterruptions").asInt(2)) context.playbackConfig.put("disclosureBargeInMode", "DISABLED");
        context.pendingActionType = "SPEAK";
        context.pendingActionText = answer + "\n" + context.disclosureText;
        context.outputMessages.add(context.pendingActionText);
        execution.setStatus("WAITING_TTS");
        createWait(execution, node, "TTS", 120);
    }

    private boolean applyRule(AiWorkflowExecution execution, AiWorkflowVersion version, JsonNode node, RuntimeContext context, String event, String text) {
        LocalDateTime ruleStartedAt = LocalDateTime.now();
        JsonNode rules = AiWorkflowConversationRules.effective(definition(version), node);
        Map<String, Object> ruleDetails = new LinkedHashMap<>();
        JsonNode rule;
        if (event == null) {
            var match = ruleMatcher.match(rules, node, text, execution.getAiAgentId(), context.variables);
            rule = match.rule();
            ruleDetails.putAll(match.details());
            if (rule == null && !ruleDetails.isEmpty()) logNode(execution, node, new AiWorkflowNodeResult("RULE_CHECK", null,
                "未触发公共规则，继续当前流程", null, Map.of("workflow.rule.details", ruleDetails)), text, ruleStartedAt, null);
        } else {
            rule = AiWorkflowConversationRules.match(rules, event, text);
            ruleDetails.put("matchReason", "EVENT");
            ruleDetails.put("aiCalled", false);
        }
        if (rule == null) return false;
        String type = rule.path("event").asText();
        String counter = "workflow.rules." + node.path("id").asText() + "." + type + ".count";
        int count = context.variables.get(counter) instanceof Number value ? value.intValue() + 1 : 1;
        context.variables.put(counter, count);
        boolean limit = event == null || count >= rule.path("maxCount").asInt(2);
        if (!limit && !"SILENCE".equals(event)) return false;
        String output = limit ? rule.path("replyText").asText("") : rule.path("retryText").asText("请问您还在听吗？");
        context.variables.put("workflow.lastRule", type);
        ruleDetails.put("event", type);
        ruleDetails.put("eventLabel", AiWorkflowConversationRules.label(type));
        ruleDetails.put("count", count);
        ruleDetails.put("maxCount", rule.path("maxCount").asInt(2));
        ruleDetails.put("action", limit ? rule.path("action").asText("HANGUP") : "RETRY");
        logNode(execution, node, new AiWorkflowNodeResult("RULE", null, "公共规则：" + AiWorkflowConversationRules.label(type), null,
            Map.of("workflow.rule.details", ruleDetails)), text, ruleStartedAt, null);
        context.playbackNodeId = node.path("id").asText();
        context.playbackConfig = new LinkedHashMap<>(Map.of("nodeBargeInMode", "DISABLED"));
        if (limit) {
            if (context.disclosureNodeId != null) context.variables.put("workflow.disclosure." + context.disclosureNodeId, "CANCELLED_BY_RULE");
            context.disclosureNodeId = null;
            context.disclosureText = null;
            context.resumeSameNode = false;
            clearPendingAction(context);
        }
        if (limit && (output.isBlank() || "TEST".equals(execution.getChannelType()))) {
            if (!output.isBlank()) context.outputMessages.add(output);
            completeDirectAction(execution, context, rule.path("action").asText("HANGUP"), rule.path("queueCode").asText(""));
        } else {
            context.pendingActionType = "SPEAK";
            context.pendingActionText = output;
            context.outputMessages.add(output);
            if (limit) { context.afterTtsActionType = rule.path("action").asText("HANGUP"); context.afterTtsActionTarget = rule.path("queueCode").asText(""); }
            execution.setStatus("WAITING_TTS");
            createWait(execution, node, "TTS", 120);
        }
        return true;
    }

    private boolean isVoiceChannel(String channelType) {
        return channelType != null && channelType.startsWith("VOICE_");
    }

    private void waitForRetryInput(AiWorkflowExecution execution, JsonNode node, RuntimeContext context,
                                   String output, boolean streamAi) {
        context.resumeSameNode = true;
        if ("TEST".equals(execution.getChannelType())) {
            execution.setStatus("WAITING_INPUT");
            context.pendingActionType = "WAIT_INPUT";
            createWait(execution, node, "INPUT", 3600);
            return;
        }
        context.pendingActionType = streamAi ? "STREAM_AI" : "SPEAK";
        context.pendingActionText = output;
        context.pendingActionTarget = streamAi ? "MODEL_REPLY" : null;
        execution.setStatus("WAITING_TTS");
        createWait(execution, node, "TTS", 120);
    }

    private void speakThenAction(AiWorkflowExecution execution, JsonNode node, RuntimeContext context,
                                 AiWorkflowNodeResult result) {
        if ("TEST".equals(execution.getChannelType())) {
            completeDirectAction(execution, context, result.waitType(), result.branchValue());
            return;
        }
        context.pendingActionType = "SPEAK";
        context.pendingActionText = result.output();
        context.afterTtsActionType = result.waitType();
        context.afterTtsActionTarget = result.branchValue();
        execution.setStatus("WAITING_TTS");
        createWait(execution, node, "TTS", 120);
    }

    private void completeDirectAction(AiWorkflowExecution execution, RuntimeContext context,
                                      String actionType, String target) {
        switch (actionType == null ? "" : actionType) {
            case "TRANSFER_QUEUE", "TRANSFER_EXTENSION", "TRANSFER_IVR" -> {
                context.pendingActionType = actionType;
                context.pendingActionTarget = target;
                finish(execution, "TRANSFERRED");
            }
            case "HANGUP" -> {
                context.pendingActionType = "HANGUP";
                finish(execution, "COMPLETED");
            }
            case "END" -> {
                context.pendingActionType = "COMPLETED";
                finish(execution, "COMPLETED");
            }
            default -> fail(execution, "INVALID_DIRECT_ACTION", "不支持的意图兜底动作：" + actionType);
        }
    }

    private void resumeWait(String executionId, String waitType, String status) {
        AiWorkflowWait wait = activeWait(executionId);
        if (wait == null || !waitType.equals(wait.getWaitType())) throw new ServiceException("工作流等待令牌不存在或已失效");
        wait.setStatus(status);
        wait.setResumedAt(LocalDateTime.now());
        waitMapper.updateById(wait);
    }

    private void clearPendingAction(RuntimeContext context) {
        context.pendingActionType = null;
        context.pendingActionText = null;
        context.pendingActionTarget = null;
        context.afterTtsActionType = null;
        context.afterTtsActionTarget = null;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> workflowSettings(JsonNode definition) {
        JsonNode settings = definition.path("settings");
        return settings.isObject() ? OBJECT_MAPPER.convertValue(settings, Map.class) : Map.of();
    }

    private void createWait(AiWorkflowExecution execution, JsonNode node, String waitType, long timeoutSeconds) {
        AiWorkflowWait wait = new AiWorkflowWait();
        wait.setExecutionId(execution.getExecutionId());
        wait.setNodeId(node.path("id").asText());
        wait.setWaitType(waitType);
        wait.setWaitToken(UUID.randomUUID().toString());
        wait.setExpectedInputType(("INPUT".equals(waitType) || SubflowReturnNodeHandler.WAIT_TYPE.equals(waitType)) ? "FINAL_TEXT" : "CALLBACK");
        wait.setStatus("WAITING");
        wait.setExpiresAt(LocalDateTime.now().plusSeconds(Math.max(1, timeoutSeconds)));
        waitMapper.insert(wait);
    }

    private Long logNode(AiWorkflowExecution execution, JsonNode node, AiWorkflowNodeResult result, String currentInput,
                         LocalDateTime startedAt, Exception exception) {
        AiWorkflowNodeLog log = new AiWorkflowNodeLog();
        log.setExecutionId(execution.getExecutionId());
        log.setNodeId(node.path("id").asText());
        log.setNodeType(node.path("type").asText());
        log.setNodeName(node.path("name").asText(node.path("type").asText()));
        log.setTurnNo(execution.getTurnNo());
        log.setAttemptNo(1);
        log.setInputSummary(trim(currentInput, 1000));
        log.setOutputSummary(trim(result == null ? null : result.output(), 2000));
        if (result != null && "DIALOGUE_STEP".equals(node.path("type").asText())) {
            Map<String, Object> details = new LinkedHashMap<>();
            String prefix = "workflow.dialogue." + node.path("id").asText() + ".";
            for (String field : List.of("aiCalled", "decision", "confidence", "thresholdPercent", "evidence", "optionCode", "reason", "matchReason", "timings", "missingFields", "limitReached", "promptPreview", "knowledgeTrace")) {
                if (result.variableUpdates().containsKey(prefix + field)) {
                    Object value = result.variableUpdates().get(prefix + field);
                    details.put(field, value instanceof String text ? trim(text, "promptPreview".equals(field) ? 1000 : 200) : value);
                }
            }
            var config = node.path("config");
            if (result.branchValue() != null) details.put("branchLabel", trim(org.dromara.ai.workflow.handler.DialogueStepNodeHandler.branchLabel(config, result.branchValue()), 60));
            if (details.get("optionCode") instanceof String code && !code.isBlank()) details.put("optionLabel", trim(org.dromara.ai.workflow.handler.DialogueStepNodeHandler.branchLabel(config, "OPTION_" + code), 60));
            if (result.variableUpdates().get(prefix + "matchedBranches") instanceof List<?> matches) {
                details.put("matchedLabels", matches.stream().limit(10).map(value -> trim(org.dromara.ai.workflow.handler.DialogueStepNodeHandler.branchLabel(config, String.valueOf(value)), 30)).toList());
            }
            try {
                String output = trim(result.output() == null ? "" : result.output(), 600);
                String payload = OBJECT_MAPPER.writeValueAsString(Map.of("output", output, "details", details));
                if (payload.length() > 1980) {
                    details.put("detailsTruncated", true);
                    details.remove("missingFields");
                    details.remove("evidence");
                    payload = OBJECT_MAPPER.writeValueAsString(Map.of("output", trim(output, 200), "details", details));
                }
                if (payload.length() > 1980) {
                    details.remove("matchedLabels");
                    details.put("detailsTruncated", true);
                    if (details.get("promptPreview") instanceof String prompt) details.put("promptPreview", trim(prompt, 450));
                    payload = OBJECT_MAPPER.writeValueAsString(Map.of("output", "", "details", details));
                }
                if (payload.length() <= 1980) log.setOutputSummary("DIALOGUE_TRACE:" + payload);
            } catch (Exception ignored) { /* Keep ordinary output if trace encoding fails. */ }
        }
        if (result != null && result.variableUpdates().get("workflow.rule.details") instanceof Map<?, ?> details) {
            try {
                String payload = OBJECT_MAPPER.writeValueAsString(Map.of("output", result.output(), "details", details));
                if (payload.length() <= 1980) log.setOutputSummary("RULE_TRACE:" + payload);
            } catch (Exception ignored) { /* Keep the plain rule output if encoding fails. */ }
        }
        log.setExecutionStatus(exception == null ? result.status() : "FAILED");
        log.setBranchValue(result == null ? null : result.branchValue());
        if (exception != null) {
            log.setErrorCode("NODE_EXECUTION_FAILED");
            log.setErrorMessage(trim(exception.getMessage(), 1000));
        }
        log.setStartedAt(startedAt);
        log.setEndedAt(LocalDateTime.now());
        log.setDurationMs(Duration.between(startedAt, log.getEndedAt()).toMillis());
        nodeLogMapper.insert(log);
        return log.getId();
    }

    private String nextNodeId(JsonNode definition, String source, String branch) {
        List<JsonNode> outgoing = new ArrayList<>();
        definition.path("edges").forEach(edge -> {
            if (source.equals(edge.path("source").asText())) outgoing.add(edge);
        });
        JsonNode selected = branch == null
            ? outgoing.stream().filter(edge -> edge.path("condition").asText("").isBlank()).findFirst()
                .orElse(outgoing.size() == 1 ? outgoing.get(0) : null)
            : outgoing.stream().filter(edge -> branch.equals(edge.path("condition").asText())).findFirst().orElse(null);
        if (selected == null) throw new ServiceException("节点没有可执行的后续分支：" + source + (branch == null ? "" : " / " + branch));
        return selected.path("target").asText();
    }

    private JsonNode findNode(JsonNode definition, String nodeId) {
        for (JsonNode node : definition.path("nodes")) if (nodeId.equals(node.path("id").asText())) return node;
        throw new ServiceException("工作流节点不存在：" + nodeId);
    }

    private String findStartNode(JsonNode definition) {
        for (JsonNode node : definition.path("nodes")) if ("START".equals(node.path("type").asText())) return node.path("id").asText();
        throw new ServiceException("工作流没有开始节点");
    }

    private JsonNode definition(AiWorkflowVersion version) {
        try {
            return OBJECT_MAPPER.readTree(version.getDefinitionJson());
        } catch (Exception exception) {
            throw new ServiceException("AI 编排定义无法解析：" + exception.getMessage());
        }
    }

    private String writeContext(RuntimeContext context) {
        try {
            return OBJECT_MAPPER.writeValueAsString(context);
        } catch (Exception exception) {
            throw new ServiceException("工作流上下文无法保存：" + exception.getMessage());
        }
    }

    private RuntimeContext readContext(String json) {
        if (json == null || json.isBlank()) return new RuntimeContext();
        try {
            return OBJECT_MAPPER.readValue(json, RuntimeContext.class);
        } catch (Exception exception) {
            throw new ServiceException("工作流上下文无法读取：" + exception.getMessage());
        }
    }

    private AiWorkflowExecution requireExecution(String executionId) {
        AiWorkflowExecution value = executionMapper.selectOne(new LambdaQueryWrapper<AiWorkflowExecution>()
            .eq(AiWorkflowExecution::getExecutionId, executionId).last("limit 1"));
        if (value == null) throw new ServiceException("工作流测试执行不存在");
        return value;
    }

    private AiWorkflowVersion requireVersion(Long id) {
        AiWorkflowVersion value = versionMapper.selectById(id);
        if (value == null) throw new ServiceException("工作流版本不存在");
        return value;
    }

    private AiWorkflowWait activeWait(String executionId) {
        return waitMapper.selectOne(new LambdaQueryWrapper<AiWorkflowWait>()
            .eq(AiWorkflowWait::getExecutionId, executionId).eq(AiWorkflowWait::getStatus, "WAITING")
            .orderByDesc(AiWorkflowWait::getId).last("limit 1"));
    }

    private void updateExecution(AiWorkflowExecution execution) {
        if (executionMapper.updateById(execution) == 0) throw new ServiceException("工作流执行状态已被其他请求更新，请刷新后重试");
    }

    private void fail(AiWorkflowExecution execution, String code, String message) {
        execution.setStatus("FAILED");
        execution.setFailureCode(code);
        execution.setFailureMessage(trim(message, 1000));
        execution.setEndedAt(LocalDateTime.now());
    }

    private void finish(AiWorkflowExecution execution, String status) {
        execution.setStatus(status);
        execution.setEndedAt(LocalDateTime.now());
    }

    private boolean isTerminal(String status) {
        return List.of("COMPLETED", "TRANSFERRED", "FAILED", "TERMINATED").contains(status);
    }

    private AiWorkflowTestExecutionResponse response(AiWorkflowExecution execution, AiWorkflowVersion version, RuntimeContext context) {
        AiWorkflowTestExecutionResponse result = new AiWorkflowTestExecutionResponse();
        result.setExecutionId(execution.getExecutionId());
        result.setWorkflowId(execution.getWorkflowId());
        result.setWorkflowVersionId(execution.getWorkflowVersionId());
        result.setWorkflowVersionNo(version.getVersionNo());
        result.setStatus(execution.getStatus());
        result.setCurrentNodeId(execution.getCurrentNodeId());
        result.setTurnNo(execution.getTurnNo());
        result.setSpokenDigitPrompt(context.spokenDigitPrompt);
        result.setOutputMessages(new ArrayList<>(context.outputMessages));
        result.setVariables(new LinkedHashMap<>(context.variables));
        result.setFailureMessage(execution.getFailureMessage());
        if (context.digitConfig != null) {
            result.setDigitCount(context.digitConfig.digitCount());
            result.setDigitTimeoutSeconds(context.digitConfig.timeoutSeconds());
        }
        AiWorkflowWait wait = activeWait(execution.getExecutionId());
        if (wait != null) {
            result.setWaitingType(wait.getWaitType());
            result.setWaitingToken(wait.getWaitToken());
        }
        result.setTraces(nodeLogMapper.selectList(new LambdaQueryWrapper<AiWorkflowNodeLog>()
                .eq(AiWorkflowNodeLog::getExecutionId, execution.getExecutionId()).orderByAsc(AiWorkflowNodeLog::getId))
            .stream().map(log -> {
                AiWorkflowNodeTraceResponse trace = traceResponse(log);
                if ("TEST".equals(execution.getChannelType()) && log.getId() != null) {
                    trace.setTicketPreview(context.ticketPreviews.get(log.getId().toString()));
                }
                return trace;
            }).toList());
        return result;
    }

    private AiWorkflowVoiceExecutionResponse voiceResponse(AiWorkflowExecution execution, RuntimeContext context) {
        AiWorkflowVoiceExecutionResponse result = new AiWorkflowVoiceExecutionResponse();
        result.setExecutionId(execution.getExecutionId());
        result.setWorkflowId(execution.getWorkflowId());
        result.setWorkflowVersionId(execution.getWorkflowVersionId());
        result.setStatus(execution.getStatus());
        result.setActionType(context.pendingActionType);
        result.setPlaybackNodeId(context.playbackNodeId);
        result.setPlaybackConfig(context.playbackConfig);
        if (context.digitConfig != null) {
            result.setDigitCount(context.digitConfig.digitCount());
            result.setDigitTimeoutSeconds(context.digitConfig.timeoutSeconds());
        }
        result.setText(context.pendingActionText);
        result.setTarget(context.pendingActionTarget);
        result.setCustomerQuestion("KNOWLEDGE_QUERY".equals(context.pendingActionTarget)
            && context.pendingActionText != null && context.pendingActionText.equals(context.lastInput));
        result.setFailureMessage(execution.getFailureMessage());
        AiWorkflowWait wait = activeWait(execution.getExecutionId());
        if (wait != null) result.setWaitingToken(wait.getWaitToken());
        return result;
    }

    private AiWorkflowNodeTraceResponse traceResponse(AiWorkflowNodeLog value) {
        AiWorkflowNodeTraceResponse result = new AiWorkflowNodeTraceResponse();
        result.setId(value.getId());
        result.setNodeId(value.getNodeId());
        result.setNodeType(value.getNodeType());
        result.setNodeName(value.getNodeName());
        result.setTurnNo(value.getTurnNo());
        result.setStatus(value.getExecutionStatus());
        result.setBranchValue(value.getBranchValue());
        result.setInputSummary(value.getInputSummary());
        result.setOutputSummary(value.getOutputSummary());
        if (value.getOutputSummary() != null && value.getOutputSummary().startsWith("RULE_TRACE:")) {
            try {
                JsonNode payload = OBJECT_MAPPER.readTree(value.getOutputSummary().substring("RULE_TRACE:".length()));
                result.setOutputSummary(payload.path("output").asText());
                result.setRuleDetails(OBJECT_MAPPER.convertValue(payload.path("details"), Map.class));
            } catch (Exception ignored) { /* Older traces remain plain text. */ }
        }
        if ("DIALOGUE_STEP".equals(value.getNodeType()) && value.getOutputSummary() != null && value.getOutputSummary().startsWith("DIALOGUE_TRACE:")) {
            try {
                JsonNode payload = OBJECT_MAPPER.readTree(value.getOutputSummary().substring("DIALOGUE_TRACE:".length()));
                result.setOutputSummary(payload.path("output").asText());
                result.setDialogueDetails(OBJECT_MAPPER.convertValue(payload.path("details"), Map.class));
            } catch (Exception ignored) { /* Older or truncated traces remain readable as plain text. */ }
        }
        result.setDurationMs(value.getDurationMs());
        result.setStartedAt(value.getStartedAt());
        return result;
    }

    private String trim(String value, int max) {
        if (value == null) return null;
        return value.length() <= max ? value : value.substring(0, max);
    }

    @Data
    private static class RuntimeContext {
        public DtmfCaptureNodeHandler.Config digitConfig;
        private SpokenDigitCapture.State spokenDigits;
        private String spokenDigitPrompt;
        private Map<String, Object> variables = new LinkedHashMap<>();
        private Map<String, AiWorkflowTicketPreview> ticketPreviews = new LinkedHashMap<>();
        private JsonNode ticketDraftConfig;
        private List<String> outputMessages = new ArrayList<>();
        private String lastInput;
        private String playbackNodeId;
        private Map<String, Object> playbackConfig;
        private String pendingActionType;
        private String pendingActionText;
        private String pendingActionTarget;
        private boolean resumeSameNode;
        private int subflowWaitCount;
        private int subflowClarifications;
        private String subflowDefinitionHash;
        private AiBusinessCapabilitySnapshot capabilitySnapshot;
        private String disclosureNodeId;
        private String disclosureText;
        private int disclosureInterruptions;
        private String afterTtsActionType;
        private String afterTtsActionTarget;
    }
}
