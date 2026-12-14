package org.dromara.ai.service.impl;

import org.dromara.ai.workflow.handler.BusinessServiceNodeHandler;

import org.dromara.ai.workflow.handler.DtmfCaptureNodeHandler;
import org.dromara.ai.workflow.handler.SpokenDigitCapture;
import org.dromara.ai.workflow.handler.SubflowReturnNodeHandler;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.dromara.ai.domain.AiAgent;
import org.dromara.ai.domain.AiAgentWorkflowBinding;
import org.dromara.ai.domain.AiWorkflow;
import org.dromara.ai.domain.AiWorkflowVersion;
import org.dromara.ai.domain.request.AiAgentWorkflowBindingRequest;
import org.dromara.ai.domain.request.AiWorkflowDraftRequest;
import org.dromara.ai.domain.request.AiWorkflowRequest;
import org.dromara.ai.domain.response.AiAgentWorkflowBindingResponse;
import org.dromara.ai.domain.response.AiWorkflowResponse;
import org.dromara.ai.domain.response.AiWorkflowValidationResponse;
import org.dromara.ai.domain.response.AiWorkflowVersionResponse;
import org.dromara.ai.domain.response.AiWorkflowMediaOptionResponse;
import org.dromara.ai.knowledge.KnowledgeTextUtils;
import org.dromara.ai.mapper.AiAgentMapper;
import org.dromara.ai.mapper.AiAgentWorkflowBindingMapper;
import org.dromara.ai.mapper.AiWorkflowMapper;
import org.dromara.ai.mapper.AiWorkflowVersionMapper;
import org.dromara.resource.media.domain.MediaAsset;
import org.dromara.resource.media.domain.MediaAssetCategory;
import org.dromara.resource.media.mapper.MediaAssetMapper;
import org.dromara.ai.service.AiWorkflowApplicationService;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.license.LicenseResourceQuota;
import org.dromara.license.LicenseResourceQuota.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AiWorkflowApplicationServiceImpl implements AiWorkflowApplicationService {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final Set<String> SCENE_TYPES = Set.of("VOICE_INBOUND", "VOICE_OUTBOUND", "ONLINE_CHAT", "COMMON", SubflowReturnNodeHandler.SCENE);
    private static final Set<String> BINDING_SCENES = Set.of("VOICE_INBOUND", "VOICE_OUTBOUND", "ONLINE_CHAT");
    private static final Set<String> NODE_TYPES = Set.of(
        "START", "END", "WAIT_INPUT", DtmfCaptureNodeHandler.TYPE, SpokenDigitCapture.TYPE, SubflowReturnNodeHandler.TYPE, "SET_VARIABLE", "CONDITION", "LOOP_LIMIT", "TEMPLATE_REPLY", "DIALOGUE_STEP",
        "KNOWLEDGE_QUERY", "MODEL_REPLY", "INTENT_ROUTE", "SLOT_EXTRACT", "CONFIRM",
        "CUSTOMER_QUERY", "CUSTOMER_UPDATE", "FOLLOW_UP_CREATE", "TICKET_DRAFT_CREATE",
        "TICKET_CREATE", "TICKET_DRAFT_PREPARE", "AUTO_OUTBOUND_WRITEBACK", "DO_NOT_CALL_ADD", "HTTP_REQUEST", BusinessServiceNodeHandler.TYPE,
        "TRANSFER_QUEUE", "TRANSFER_EXTENSION", "TRANSFER_IVR", "PLAY_MEDIA", "HANGUP"
    );
    private static final Set<String> TERMINAL_TYPES = Set.of(
        "END", "TRANSFER_QUEUE", "TRANSFER_EXTENSION", "TRANSFER_IVR", "HANGUP", SubflowReturnNodeHandler.TYPE
    );
    private static final Set<String> CONDITION_OPERATORS = Set.of(
        "EQ", "NE", "CONTAINS", "NOT_CONTAINS", "GT", "GE", "LT", "LE", "EMPTY", "NOT_EMPTY"
    );
    private static final Set<String> OUTBOUND_RESULT_CODES = Set.of(
        "INTERESTED", "NOT_INTERESTED", "CALLBACK_REQUESTED", "TRANSFERRED",
        "NO_INPUT", "ASR_UNRECOGNIZED", "DO_NOT_CALL", "PENDING_REVIEW", "WORKFLOW_FAILED"
    );
    private static final String DEFAULT_DEFINITION = """
        {"schemaVersion":"1.0","variables":[],"nodes":[
          {"id":"start","type":"START","name":"开始","x":220,"y":160,"config":{}},
          {"id":"end","type":"END","name":"结束","x":480,"y":160,"config":{}}
        ],"edges":[{"id":"edge_start_end","source":"start","target":"end","condition":""}]}
        """;
    private static final String SUBFLOW_DEFAULT_DEFINITION = """
        {"schemaVersion":"1.0","variables":[],"nodes":[
          {"id":"start","type":"START","name":"开始","x":220,"y":160,"config":{}},
          {"id":"end","type":"SUBFLOW_RETURN","name":"返回主对话","x":480,"y":160,"config":{"returnStatus":"SUCCESS"}}
        ],"edges":[{"id":"edge_start_end","source":"start","target":"end","condition":""}]}
        """;

    private final AiWorkflowMapper workflowMapper;
    private final AiWorkflowVersionMapper versionMapper;
    private final AiAgentWorkflowBindingMapper bindingMapper;
    private final AiAgentMapper agentMapper;
    private final MediaAssetMapper mediaAssetMapper;
    private final LicenseResourceQuota licenseQuota;
    private final BusinessServiceNodeHandler businessServices;

    @Override
    public List<AiWorkflowMediaOptionResponse> mediaOptions() {
        return mediaAssetMapper.selectList(new LambdaQueryWrapper<MediaAsset>()
                .eq(MediaAsset::getEnabled, true)
                .isNotNull(MediaAsset::getLatestVersionId)
                .in(MediaAsset::getPublishStatus, List.of("PUBLISHED", "PARTIAL"))
                .notIn(MediaAsset::getCategory, MediaAssetCategory.CALL_RECORDING.name(), MediaAssetCategory.VOICEMAIL_RECORDING.name())
                .orderByAsc(MediaAsset::getAssetName))
            .stream().map(media -> {
                AiWorkflowMediaOptionResponse response = new AiWorkflowMediaOptionResponse();
                response.setId(media.getId());
                response.setAssetName(media.getAssetName());
                response.setCategory(media.getCategory());
                response.setSourceType(media.getSourceType());
                response.setDurationMs(media.getDurationMs());
                response.setPublishStatus(media.getPublishStatus());
                return response;
            }).toList();
    }

    @Override
    public List<AiWorkflowResponse> workflows() {
        List<AiWorkflow> workflows = workflowMapper.selectList(new LambdaQueryWrapper<AiWorkflow>()
            .orderByDesc(AiWorkflow::getUpdateTime));
        if (workflows.isEmpty()) return List.of();
        List<Long> ids = workflows.stream().map(AiWorkflow::getId).toList();
        Map<Long, List<AiWorkflowVersion>> versions = versionMapper.selectList(new LambdaQueryWrapper<AiWorkflowVersion>()
                .in(AiWorkflowVersion::getWorkflowId, ids)).stream()
            .collect(Collectors.groupingBy(AiWorkflowVersion::getWorkflowId));
        Map<Long, Integer> bindings = bindingMapper.selectList(new LambdaQueryWrapper<AiAgentWorkflowBinding>()
                .in(AiAgentWorkflowBinding::getWorkflowId, ids)).stream()
            .collect(Collectors.groupingBy(AiAgentWorkflowBinding::getWorkflowId, Collectors.summingInt(item -> 1)));
        return workflows.stream().map(item -> response(item, versions.getOrDefault(item.getId(), List.of()),
            bindings.getOrDefault(item.getId(), 0))).toList();
    }

    @Override
    public AiWorkflowResponse workflow(Long id) {
        AiWorkflow workflow = requireWorkflow(id);
        return response(workflow, workflowVersions(id), bindingCount(id));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long create(AiWorkflowRequest request) {
        if (Boolean.TRUE.equals(request.getEnabled())) licenseQuota.lock();
        validateRequest(request);
        ensureCode(request.getWorkflowCode(), null);
        if (Boolean.TRUE.equals(request.getEnabled())) licenseQuota.requireCapacity(Resource.AI_ROBOTS, 1);
        AiWorkflow workflow = new AiWorkflow();
        fill(workflow, request);
        workflowMapper.insert(workflow);
        AiWorkflowDraftRequest draft = new AiWorkflowDraftRequest();
        draft.setVersionName("初始草稿");
        draft.setDefinitionJson(defaultDefinition(workflow));
        saveDraft(workflow.getId(), draft);
        return workflow.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void update(Long id, AiWorkflowRequest request) {
        if (Boolean.TRUE.equals(request.getEnabled())) licenseQuota.lock();
        validateRequest(request);
        AiWorkflow workflow = requireWorkflowForUpdate(id);
        if (Boolean.TRUE.equals(request.getEnabled()) && !Boolean.TRUE.equals(workflow.getEnabled())) {
            licenseQuota.requireCapacity(Resource.AI_ROBOTS, 1);
        }
        ensureCode(request.getWorkflowCode(), id);
        if (!Objects.equals(workflow.getSceneType(), request.getSceneType()) && bindingCount(id) > 0) {
            throw new ServiceException("AI 编排已绑定助手，不能修改使用场景");
        }
        fill(workflow, request);
        workflowMapper.updateById(workflow);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        AiWorkflow workflow = requireWorkflowForUpdate(id);
        if (bindingCount(id) > 0 || workflow.getCurrentPublishedVersionId() != null) {
            throw new ServiceException("AI 编排已发布或已绑定助手，不能删除，可改为停用");
        }
        versionMapper.delete(new LambdaQueryWrapper<AiWorkflowVersion>().eq(AiWorkflowVersion::getWorkflowId, id));
        workflowMapper.deleteById(workflow);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void setEnabled(Long id, boolean enabled) {
        if (enabled) licenseQuota.lock();
        AiWorkflow workflow = requireWorkflowForUpdate(id);
        if (enabled && !Boolean.TRUE.equals(workflow.getEnabled())) {
            licenseQuota.requireCapacity(Resource.AI_ROBOTS, 1);
        }
        workflow.setEnabled(enabled);
        workflowMapper.updateById(workflow);
    }

    @Override
    public List<AiWorkflowVersionResponse> versions(Long workflowId) {
        requireWorkflow(workflowId);
        return workflowVersions(workflowId).stream().map(this::versionResponse).toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long restoreDraft(Long workflowId, Integer versionNo, Long expectedDraftId, String expectedDraftHash) {
        requireWorkflowForUpdate(workflowId);
        AiWorkflowVersion source = publishedSnapshot(workflowId, versionNo);
        AiWorkflowVersion draft = currentDraft(workflowId);
        if (!Objects.equals(expectedDraftId, draft == null ? null : draft.getId())
            || !Objects.equals(expectedDraftHash, draft == null ? null : draft.getDefinitionHash())) {
            throw new ServiceException("草稿已变更，请刷新版本记录并重新确认");
        }
        AiWorkflowDraftRequest request = new AiWorkflowDraftRequest();
        request.setVersionName("从 v" + versionNo + " 恢复");
        request.setDefinitionJson(source.getDefinitionJson());
        return saveDraft(workflowId, request);
    }

    @Override
    public List<AiAgentWorkflowBindingResponse> workflowBindings(Long workflowId) {
        AiWorkflow workflow = requireWorkflow(workflowId);
        List<AiAgentWorkflowBinding> bindings = bindingMapper.selectList(new LambdaQueryWrapper<AiAgentWorkflowBinding>()
            .eq(AiAgentWorkflowBinding::getWorkflowId, workflowId).orderByAsc(AiAgentWorkflowBinding::getAiAgentId,
                AiAgentWorkflowBinding::getSceneType));
        if (bindings.isEmpty()) return List.of();
        Map<Long, String> agentNames = agentMapper.selectBatchIds(bindings.stream()
                .map(AiAgentWorkflowBinding::getAiAgentId).distinct().toList()).stream()
            .collect(Collectors.toMap(AiAgent::getId, agent -> Objects.toString(agent.getAgentName(), "")));
        Map<Long, AiWorkflowVersion> versions = workflowVersions(workflowId).stream()
            .collect(Collectors.toMap(AiWorkflowVersion::getId, item -> item));
        return bindings.stream().map(binding -> {
            AiAgentWorkflowBindingResponse result = bindingResponse(binding, workflow, versions.get(binding.getWorkflowVersionId()));
            result.setAgentName(agentNames.get(binding.getAiAgentId()));
            return result;
        }).toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AiWorkflowVersionResponse rollback(Long workflowId, Integer versionNo, List<AiAgentWorkflowBindingRequest.Selection> bindings) {
        AiWorkflow workflow = requireWorkflowForUpdate(workflowId);
        if (!Boolean.TRUE.equals(workflow.getEnabled())) throw new ServiceException("AI 编排已停用");
        AiWorkflowVersion source = publishedSnapshot(workflowId, versionNo);
        if (!"ARCHIVED".equals(source.getStatus())) throw new ServiceException("只能回滚到历史发布版本");
        validateForPublish(source, workflow.getSceneType());
        for (JsonNode node : parseDefinition(source.getDefinitionJson()).path("nodes")) {
            if (!"PLAY_MEDIA".equals(node.path("type").asText())) continue;
            MediaAsset asset = mediaAssetMapper.selectById(node.path("config").path("mediaId").asText());
            if (asset == null || !Boolean.TRUE.equals(asset.getEnabled()) || asset.getLatestVersionId() == null
                || !("PUBLISHED".equals(asset.getPublishStatus()) || "PARTIAL".equals(asset.getPublishStatus()))
                || MediaAssetCategory.CALL_RECORDING.name().equals(asset.getCategory())
                || MediaAssetCategory.VOICEMAIL_RECORDING.name().equals(asset.getCategory())) {
                throw new ServiceException("历史节点「" + node.path("name").asText(node.path("id").asText())
                    + "」引用的声音媒体不可用，请恢复为草稿并修正后发布");
            }
        }
        AiWorkflowVersion version = new AiWorkflowVersion();
        version.setWorkflowId(workflowId);
        version.setVersionNo(nextVersionNo(workflowId));
        version.setVersionName("回滚自 v" + versionNo);
        version.setDefinitionJson(source.getDefinitionJson());
        version.setDefinitionHash(KnowledgeTextUtils.sha256(source.getDefinitionJson()));
        activateVersion(workflow, version);
        for (AiAgentWorkflowBindingRequest.Selection selection : bindings) {
            int updated = bindingMapper.update(null, new LambdaUpdateWrapper<AiAgentWorkflowBinding>()
                .eq(AiAgentWorkflowBinding::getId, selection.id())
                .eq(AiAgentWorkflowBinding::getWorkflowId, workflowId)
                .eq(AiAgentWorkflowBinding::getWorkflowVersionId, selection.workflowVersionId())
                .set(AiAgentWorkflowBinding::getWorkflowVersionId, version.getId()));
            if (updated != 1) throw new ServiceException("助手绑定已变更，请刷新后重新确认");
        }
        return versionResponse(version);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AiWorkflowVersionResponse draft(Long workflowId) {
        AiWorkflow workflow = requireWorkflowForUpdate(workflowId);
        AiWorkflowVersion draft = currentDraft(workflowId);
        if (draft == null) {
            AiWorkflowDraftRequest request = new AiWorkflowDraftRequest();
            AiWorkflowVersion published = workflow.getCurrentPublishedVersionId() == null ? null
                : versionMapper.selectById(workflow.getCurrentPublishedVersionId());
            request.setVersionName("新草稿");
            request.setDefinitionJson(published == null ? defaultDefinition(workflow) : published.getDefinitionJson());
            return versionResponse(versionMapper.selectById(saveDraft(workflowId, request)));
        }
        return versionResponse(draft);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long saveDraft(Long workflowId, AiWorkflowDraftRequest request) {
        requireWorkflowForUpdate(workflowId);
        JsonNode definition = parseDefinition(request.getDefinitionJson());
        String normalized = normalizeDefinition(definition);
        AiWorkflowVersion draft = currentDraft(workflowId);
        if (draft == null) {
            draft = new AiWorkflowVersion();
            draft.setWorkflowId(workflowId);
            draft.setVersionNo(nextVersionNo(workflowId));
            draft.setStatus("DRAFT");
        }
        draft.setVersionName(request.getVersionName());
        draft.setDefinitionJson(normalized);
        draft.setDefinitionHash(KnowledgeTextUtils.sha256(normalized));
        if (draft.getId() == null) versionMapper.insert(draft); else versionMapper.updateById(draft);
        return draft.getId();
    }

    @Override
    public AiWorkflowValidationResponse validateDraft(Long workflowId) {
        AiWorkflow workflow = requireWorkflow(workflowId);
        AiWorkflowVersion draft = currentDraft(workflowId);
        if (draft == null) throw new ServiceException("AI 编排没有可校验的草稿");
        return validateDefinition(draft.getDefinitionJson(), workflow.getSceneType());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AiWorkflowVersionResponse publish(Long workflowId) {
        AiWorkflow workflow = requireWorkflowForUpdate(workflowId);
        AiWorkflowVersion draft = currentDraft(workflowId);
        if (draft == null) throw new ServiceException("AI 编排没有可发布的草稿");
        validateForPublish(draft, workflow.getSceneType());
        int next = nextVersionNo(workflowId);
        if (draft.getVersionNo() < next - 1) draft.setVersionNo(next);
        activateVersion(workflow, draft);
        return versionResponse(draft);
    }

    private void validateForPublish(AiWorkflowVersion version, String scene) {
        AiWorkflowValidationResponse validation = validateDefinition(version.getDefinitionJson(), scene);
        if (!validation.isValid()) throw new ServiceException("AI 编排校验失败：" + String.join("；", validation.getErrors()));
    }

    private void activateVersion(AiWorkflow workflow, AiWorkflowVersion version) {
        List<AiWorkflowVersion> published = versionMapper.selectList(new LambdaQueryWrapper<AiWorkflowVersion>()
            .eq(AiWorkflowVersion::getWorkflowId, workflow.getId()).eq(AiWorkflowVersion::getStatus, "PUBLISHED"));
        for (AiWorkflowVersion item : published) {
            item.setStatus("ARCHIVED");
            versionMapper.updateById(item);
        }
        version.setStatus("PUBLISHED");
        version.setPublishedBy(LoginHelper.getUserId());
        version.setPublishedAt(LocalDateTime.now());
        if (version.getId() == null) versionMapper.insert(version); else versionMapper.updateById(version);
        workflow.setCurrentPublishedVersionId(version.getId());
        workflowMapper.updateById(workflow);
    }

    @Override
    public List<AiAgentWorkflowBindingResponse> agentBindings(Long agentId) {
        requireAgent(agentId);
        List<AiAgentWorkflowBinding> bindings = bindingMapper.selectList(new LambdaQueryWrapper<AiAgentWorkflowBinding>()
            .eq(AiAgentWorkflowBinding::getAiAgentId, agentId).orderByAsc(AiAgentWorkflowBinding::getSceneType));
        if (bindings.isEmpty()) return List.of();
        Map<Long, AiWorkflow> workflows = workflowMapper.selectBatchIds(bindings.stream()
                .map(AiAgentWorkflowBinding::getWorkflowId).distinct().toList()).stream()
            .collect(Collectors.toMap(AiWorkflow::getId, item -> item));
        Map<Long, AiWorkflowVersion> versions = versionMapper.selectBatchIds(bindings.stream()
                .map(AiAgentWorkflowBinding::getWorkflowVersionId).distinct().toList()).stream()
            .collect(Collectors.toMap(AiWorkflowVersion::getId, item -> item));
        return bindings.stream().map(item -> bindingResponse(item, workflows.get(item.getWorkflowId()),
            versions.get(item.getWorkflowVersionId()))).toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void saveAgentBinding(Long agentId, AiAgentWorkflowBindingRequest request) {
        requireAgent(agentId);
        if (!BINDING_SCENES.contains(request.getSceneType())) throw new ServiceException("不支持的 AI 编排绑定场景");
        AiWorkflowVersion version = versionMapper.selectById(request.getWorkflowVersionId());
        if (version == null || !"PUBLISHED".equals(version.getStatus())) throw new ServiceException("只能绑定已发布的 AI 编排版本");
        AiWorkflow workflow = requireWorkflow(version.getWorkflowId());
        if (!Boolean.TRUE.equals(workflow.getEnabled())) throw new ServiceException("AI 编排已停用");
        if (!"COMMON".equals(workflow.getSceneType()) && !workflow.getSceneType().equals(request.getSceneType())) {
            throw new ServiceException("AI 编排场景与助手绑定场景不一致");
        }
        AiAgentWorkflowBinding binding = bindingMapper.selectOne(new LambdaQueryWrapper<AiAgentWorkflowBinding>()
            .eq(AiAgentWorkflowBinding::getAiAgentId, agentId).eq(AiAgentWorkflowBinding::getSceneType, request.getSceneType()));
        if (binding == null) {
            binding = new AiAgentWorkflowBinding();
            binding.setAiAgentId(agentId);
            binding.setSceneType(request.getSceneType());
        }
        binding.setWorkflowId(workflow.getId());
        binding.setWorkflowVersionId(version.getId());
        binding.setFallbackAction(request.getFallbackAction() == null ? "DEFAULT_CONVERSATION" : request.getFallbackAction());
        binding.setEnabled(request.getEnabled() == null || request.getEnabled());
        if (binding.getId() == null) bindingMapper.insert(binding); else bindingMapper.updateById(binding);
    }

    @Override
    public void deleteAgentBinding(Long agentId, String sceneType) {
        requireAgent(agentId);
        bindingMapper.delete(new LambdaQueryWrapper<AiAgentWorkflowBinding>()
            .eq(AiAgentWorkflowBinding::getAiAgentId, agentId).eq(AiAgentWorkflowBinding::getSceneType, sceneType));
    }

    private AiWorkflowValidationResponse validateDefinition(String definitionJson, String scene) {
        AiWorkflowValidationResponse result = new AiWorkflowValidationResponse();
        JsonNode root;
        try {
            root = parseDefinition(definitionJson);
        } catch (ServiceException exception) {
            result.getErrors().add(exception.getMessage());
            result.setValid(false);
            return result;
        }
        JsonNode nodesNode = root.path("nodes");
        JsonNode edgesNode = root.path("edges");
        if (!nodesNode.isArray() || nodesNode.isEmpty()) result.getErrors().add("流程至少需要一个节点");
        if (!edgesNode.isArray()) result.getErrors().add("流程连线格式无效");
        if (!result.getErrors().isEmpty()) {
            result.setValid(false);
            return result;
        }
        Set<String> customVariableKeys = new HashSet<>();
        Set<String> customTextVariableKeys = new HashSet<>();
        JsonNode variablesNode = root.path("variables");
        if (variablesNode.isArray()) {
            variablesNode.forEach(variable -> {
                String key = variable.path("key").asText("").trim();
                if (!key.isEmpty()) customVariableKeys.add(key);
                if (!key.isEmpty() && "STRING".equals(variable.path("type").asText("STRING"))) customTextVariableKeys.add(key);
            });
        }
        Map<String, JsonNode> nodes = new HashMap<>();
        JsonNode commonIntentFallback = root.path("settings").path("intentFallback");
        try { org.dromara.ai.workflow.AiWorkflowConversationRules.validate(root.path("settings").path("conversationRules")); }
        catch (ServiceException exception) { result.getErrors().add(exception.getMessage()); }
        if (commonIntentFallback.isObject()) {
            validateIntentFallbackConfig("流程公共兜底策略", commonIntentFallback, result);
        }
        List<String> startIds = new ArrayList<>();
        for (JsonNode node : nodesNode) {
            String id = node.path("id").asText("").trim();
            String type = node.path("type").asText("").trim();
            if (id.isEmpty()) result.getErrors().add("存在没有 ID 的节点");
            else if (nodes.putIfAbsent(id, node) != null) result.getErrors().add("节点 ID 重复：" + id);
            if (!NODE_TYPES.contains(type)) result.getErrors().add("不支持的节点类型：" + type);
            if ("START".equals(type)) startIds.add(id);
            JsonNode config = "INTENT_ROUTE".equals(type)
                ? effectiveIntentConfig(node.path("config"), commonIntentFallback) : node.path("config");
            int nodeErrorStart = result.getErrors().size();
            if (SubflowReturnNodeHandler.SCENE.equals(scene) && !SubflowReturnNodeHandler.SUPPORTED_NODES.contains(type)) {
                result.getErrors().add("当前业务子流程不支持该节点：" + id);
            }
            if (BusinessServiceNodeHandler.TYPE.equals(type)) {
                if (!SubflowReturnNodeHandler.SCENE.equals(scene)) result.getErrors().add("业务服务节点仅可用于业务子流程：" + id);
                try {
                    businessServices.validate(config, customTextVariableKeys);
                } catch (ServiceException exception) {
                    result.getErrors().add(exception.getMessage() + "：" + id);
                }
            }
            if (SubflowReturnNodeHandler.TYPE.equals(type)) {
                if (!SubflowReturnNodeHandler.SCENE.equals(scene)) result.getErrors().add("返回主对话仅可用于业务子流程：" + id);
                try {
                    SubflowReturnNodeHandler.validate(config, customTextVariableKeys);
                } catch (ServiceException exception) {
                    result.getErrors().add(exception.getMessage() + "：" + id);
                }
            }
            validateNodeConfig(id, type, config, customVariableKeys, result);
            if (SpokenDigitCapture.TYPE.equals(type) && !SubflowReturnNodeHandler.SCENE.equals(scene)) {
                result.getErrors().add("语音数字采集仅支持业务子流程");
            }
            if (Set.of(DtmfCaptureNodeHandler.TYPE, SpokenDigitCapture.TYPE).contains(type)) {
                try {
                    if (SpokenDigitCapture.TYPE.equals(type)) {
                        SpokenDigitCapture.firstPrompt(config, config.path("digitCount").asInt(8));
                        SpokenDigitCapture.confirmationTemplate(config);
                        SpokenDigitCapture.extraConfirmations(config);
                    }
                    if (!customTextVariableKeys.contains(DtmfCaptureNodeHandler.config(config).outputVariable())) {
                        result.getErrors().add("按键采集输出必须选择已定义的文本变量：" + id);
                    }
                } catch (ServiceException exception) {
                    result.getErrors().add(exception.getMessage() + "：" + id);
                }
            }
            if ("DIALOGUE_STEP".equals(type) && config.path("collectedFields").isArray()) {
                for (var field : config.path("collectedFields")) {
                    if (!customTextVariableKeys.contains(field.path("key").asText(""))) {
                        result.getErrors().add("对话步骤收集字段的声明类型必须是文本：" + id);
                    }
                }
            }
            for (String message : result.getErrors().subList(nodeErrorStart, result.getErrors().size())) {
                result.getIssues().add(new AiWorkflowValidationResponse.Issue(message, id, null,
                    message.contains("业务答案") ? "answerOptions" : "config", null));
            }
        }
        if (startIds.size() != 1) result.getErrors().add("流程必须且只能包含一个开始节点");
        Map<String, Set<String>> outgoing = new HashMap<>();
        Map<String, Set<String>> conditions = new HashMap<>();
        for (JsonNode edge : edgesNode) {
            int edgeErrorStart = result.getErrors().size();
            String source = edge.path("source").asText("");
            String target = edge.path("target").asText("");
            if (!nodes.containsKey(source) || !nodes.containsKey(target)) {
                String message = "连线引用了不存在的节点：" + source + " -> " + target;
                result.getErrors().add(message);
                result.getIssues().add(new AiWorkflowValidationResponse.Issue(message, source, edge.path("id").asText(""), "target", edge.path("condition").asText("")));
                continue;
            }
            outgoing.computeIfAbsent(source, key -> new HashSet<>()).add(target);
            String sourceType = nodes.get(source).path("type").asText();
            if (SubflowReturnNodeHandler.TYPE.equals(sourceType)) {
                result.getErrors().add("返回主对话不能连接后续节点：" + source);
            }
            String condition = edge.path("condition").asText("").trim();
            if (BusinessServiceNodeHandler.TYPE.equals(sourceType) && !BusinessServiceNodeHandler.BRANCHES.contains(condition)) {
                result.getErrors().add("业务服务连线必须选择一个有效结果：" + source);
            }
            if ((DtmfCaptureNodeHandler.TYPE.equals(sourceType) || SpokenDigitCapture.TYPE.equals(sourceType))
                && !DtmfCaptureNodeHandler.BRANCHES.contains(condition)) {
                result.getErrors().add("按键采集只能连接采集成功或采集超时出口：" + source);
            }
            if (("CONDITION".equals(sourceType) || "INTENT_ROUTE".equals(sourceType) || "LOOP_LIMIT".equals(sourceType) || "DIALOGUE_STEP".equals(sourceType))
                && condition.isEmpty()) {
                result.getErrors().add("判断节点的连线必须配置分支条件：" + source);
            }
            if ("CONDITION".equals(sourceType) && !condition.isEmpty() && !Set.of("TRUE", "FALSE").contains(condition)) {
                result.getErrors().add("条件判断分支只能选择“条件成立”或“条件不成立”：" + source);
            }
            if ("LOOP_LIMIT".equals(sourceType) && !condition.isEmpty() && !Set.of("CONTINUE", "LIMIT").contains(condition)) {
                result.getErrors().add("次数限制分支只能选择“继续循环”或“达到上限”：" + source);
            }
            boolean dialogueOptionsValid = true;
            if ("DIALOGUE_STEP".equals(sourceType)) {
                try { org.dromara.ai.workflow.handler.DialogueStepNodeHandler.options(nodes.get(source).path("config")); }
                catch (ServiceException exception) { dialogueOptionsValid = false; }
            }
            if ("DIALOGUE_STEP".equals(sourceType) && dialogueOptionsValid && !dialogueBranches(nodes.get(source).path("config")).contains(condition)) {
                result.getErrors().add("对话步骤分支不在已配置的步骤出口中：" + source);
            }
            if ("INTENT_ROUTE".equals(sourceType) && !condition.isEmpty()
                && !Set.of("FALLBACK", "CONTINUE").contains(condition)
                && !configuredIntentCodes(effectiveIntentConfig(nodes.get(source).path("config"), commonIntentFallback)).contains(condition)) {
                result.getErrors().add("意图分支未包含在节点已选意图中：" + source + " / " + condition);
            }
            if (!condition.isEmpty() && !conditions.computeIfAbsent(source, key -> new HashSet<>()).add(condition)) {
                result.getErrors().add("同一节点存在重复分支条件：" + source + " / " + condition);
            }
            for (String message : result.getErrors().subList(edgeErrorStart, result.getErrors().size())) {
                result.getIssues().add(new AiWorkflowValidationResponse.Issue(message, source, edge.path("id").asText(""), "condition", condition));
            }
        }
        for (Map.Entry<String, JsonNode> entry : nodes.entrySet()) {
            String type = entry.getValue().path("type").asText();
            if (SubflowReturnNodeHandler.TYPE.equals(type)) {
                JsonNode config = entry.getValue().path("config");
                String resumeId = config.path("resumeNodeId").asText();
                if ("NEEDS_INPUT".equals(config.path("returnStatus").asText()) && !resumeId.isBlank()
                    && (!nodes.containsKey(resumeId) || !SubflowReturnNodeHandler.RESUME_NODE_TYPES.contains(nodes.get(resumeId).path("type").asText()))) {
                    result.getErrors().add("续跑节点必须选择本流程的条件判断、记录流程信息或业务服务节点：" + entry.getKey());
                }
            }
            if (BusinessServiceNodeHandler.TYPE.equals(type)
                && !conditions.getOrDefault(entry.getKey(), Set.of()).containsAll(BusinessServiceNodeHandler.BRANCHES)) {
                result.getErrors().add("业务服务需要连接成功、未查到、缺参和失败四个出口：" + entry.getKey());
            }
            if ((DtmfCaptureNodeHandler.TYPE.equals(type) || SpokenDigitCapture.TYPE.equals(type))
                && !conditions.getOrDefault(entry.getKey(), Set.of()).containsAll(DtmfCaptureNodeHandler.BRANCHES)) {
                result.getErrors().add("按键采集需要连接采集成功和采集超时两个出口：" + entry.getKey());
            }
            if ("DIALOGUE_STEP".equals(type) && !conditions.getOrDefault(entry.getKey(), Set.of()).containsAll(dialogueBranches(entry.getValue().path("config")))) {
                result.getErrors().add("对话步骤必须配置全部业务选项或确认完成、明确拒绝、澄清上限出口：" + entry.getKey());
            }
            if (!TERMINAL_TYPES.contains(type) && outgoing.getOrDefault(entry.getKey(), Set.of()).isEmpty()) {
                result.getErrors().add("非终止节点没有后续连线：" + entry.getKey());
            }
            if ("INTENT_ROUTE".equals(type)) {
                JsonNode config = effectiveIntentConfig(entry.getValue().path("config"), commonIntentFallback);
                Set<String> configuredCodes = configuredIntentCodes(config);
                Set<String> configuredBranches = conditions.getOrDefault(entry.getKey(), Set.of());
                configuredCodes.stream()
                    .filter(code -> !configuredBranches.contains(code))
                    .forEach(code -> result.getErrors().add(
                        "意图判断节点已选择意图，但未配置对应连线：" + entry.getKey() + " / " + code));
                String requiredFallbackBranch = requiredIntentFallbackBranch(config);
                if (requiredFallbackBranch != null && !configuredBranches.contains(requiredFallbackBranch)) {
                    String branchName = "FALLBACK".equals(requiredFallbackBranch) ? "未命中任何意图" : "未命中后继续";
                    result.getErrors().add("意图判断节点缺少“" + branchName + "”连线：" + entry.getKey());
                }
            }
            if ("LOOP_LIMIT".equals(type)) {
                Set<String> configuredBranches = conditions.getOrDefault(entry.getKey(), Set.of());
                if (!configuredBranches.contains("CONTINUE")) {
                    result.getErrors().add("次数限制节点缺少“继续循环”连线：" + entry.getKey());
                }
                if (!configuredBranches.contains("LIMIT")) {
                    result.getErrors().add("次数限制节点缺少“达到上限”连线：" + entry.getKey());
                }
            }
        }
        if (startIds.size() == 1) {
            Set<String> reachable = reachable(startIds.get(0), outgoing);
            for (String nodeId : nodes.keySet()) {
                if (!reachable.contains(nodeId)) result.getErrors().add("存在从开始节点不可达的节点：" + nodeId);
            }
            if (hasCycle(startIds.get(0), outgoing, new HashSet<>(), new HashSet<>())) {
                Map<String, Set<String>> unsafeOutgoing = outgoingWithoutControlledLoopEdges(edgesNode, nodes);
                if (hasCycle(startIds.get(0), unsafeOutgoing, new HashSet<>(), new HashSet<>())) {
                    result.getErrors().add("循环连线必须经过次数限制节点的“继续循环”分支，且“达到上限”分支必须离开循环");
                }
            }
        }
        if (nodes.values().stream().noneMatch(node -> TERMINAL_TYPES.contains(node.path("type").asText()))) {
            result.getWarnings().add("流程没有结束、挂机或转接节点");
        }
        result.setValid(result.getErrors().isEmpty());
        return result;
    }

    private Set<String> dialogueBranches(JsonNode config) {
        try { return org.dromara.ai.workflow.handler.DialogueStepNodeHandler.branches(config); }
        catch (ServiceException exception) { return Set.of("DECLINED", "LIMIT"); }
    }

    private void validateNodeConfig(String nodeId, String type, JsonNode config, Set<String> customVariableKeys,
                                    AiWorkflowValidationResponse result) {
        if (Set.of("DIALOGUE_STEP", "TEMPLATE_REPLY").contains(type)) {
            try {
                String mode = org.dromara.ai.workflow.AiWorkflowAnswerPolicy.mode(config, "TEMPLATE_REPLY".equals(type));
                if ("DIALOGUE_STEP".equals(type) && !"OFF".equals(mode) && !config.path("aiUnderstandingEnabled").asBoolean(false)) result.getErrors().add("对话步骤开启插问回答需要开启 AI 辅助理解：" + nodeId);
            } catch (ServiceException exception) { result.getErrors().add(exception.getMessage() + "：" + nodeId); }
        }
        if (!Set.of("INHERIT", "DISABLED", "OVERRIDE").contains(config.path("conversationRuleMode").asText("INHERIT"))) result.getErrors().add("公共规则继承方式无效：" + nodeId);
        if ("OVERRIDE".equals(config.path("conversationRuleMode").asText())) {
            try { org.dromara.ai.workflow.AiWorkflowConversationRules.validate(config.path("conversationRules")); }
            catch (ServiceException exception) { result.getErrors().add(exception.getMessage() + "：" + nodeId); }
        }
        if (config.path("requiredDisclosure").asBoolean(false)) {
            if (!"TEMPLATE_REPLY".equals(type) || config.path("text").asText("").isBlank()) result.getErrors().add("必要告知仅支持非空的固定模板回复：" + nodeId);
            if (!Set.of("DISABLED", "REPLAY_AFTER_REPLY").contains(config.path("disclosureBargeInMode").asText("DISABLED"))) result.getErrors().add("必要告知打断策略无效：" + nodeId);
            if (config.path("disclosureMaxInterruptions").asInt(2) < 1 || config.path("disclosureMaxInterruptions").asInt(2) > 5) result.getErrors().add("必要告知最多打断次数应为 1 到 5：" + nodeId);
        }
        if ("DIALOGUE_STEP".equals(type)) {
            try {
                org.dromara.ai.workflow.handler.DialogueStepNodeHandler.confidenceThresholdPercent(config);
                org.dromara.ai.workflow.handler.DialogueStepNodeHandler.options(config);
            }
            catch (ServiceException exception) { result.getErrors().add(exception.getMessage() + "：" + nodeId); }
            if (config.has("collectedFields")) {
                var fields = config.path("collectedFields");
                if (!fields.isArray() || fields.size() > 10) result.getErrors().add("对话步骤最多选择 10 个流程文本字段：" + nodeId);
                for (var field : fields) {
                    String fieldKey = field.path("key").asText("");
                    if (!fieldKey.startsWith("workflow.custom_") || !customVariableKeys.contains(fieldKey) || !"STRING".equals(field.path("type").asText("STRING"))) {
                        result.getErrors().add("对话步骤收集字段必须是已声明的流程文本变量：" + nodeId + " / " + fieldKey);
                    }
                }
                if (fields.size() > 0 && !config.path("aiUnderstandingEnabled").asBoolean(false)) result.getErrors().add("对话步骤收集字段需要开启 AI 辅助理解：" + nodeId);
            }
            for (String key : List.of("goal", "text", "retryText")) {
                if (config.path(key).asText("").isBlank()) result.getErrors().add("对话步骤缺少目标或提问/澄清话术：" + nodeId + " / " + key);
            }
            var accepted = org.dromara.ai.workflow.handler.DialogueStepNodeHandler.answers(config.path("acceptedAnswers").asText(""));
            var declined = org.dromara.ai.workflow.handler.DialogueStepNodeHandler.answers(config.path("declinedAnswers").asText(""));
            boolean acceptedDefined = "INTENT".equals(config.path("acceptedMatchMode").asText("EXACT"))
                ? !config.path("acceptedIntentCodes").isEmpty() : !accepted.isEmpty();
            JsonNode collectedFields = config.path("collectedFields");
            boolean canCompleteByCollection = collectedFields.isArray() && !collectedFields.isEmpty()
                && config.path("aiUnderstandingEnabled").asBoolean(false) && config.path("aiAutoAdvance").asBoolean(false);
            if (!acceptedDefined && config.path("answerOptions").isEmpty() && !canCompleteByCollection) {
                result.getErrors().add("对话步骤必须填写明确通过的回答或业务答案选项；仅采集字段时，请配置必填文本字段并开启 AI 辅助理解和高置信度推进：" + nodeId);
            }
            if (config.path("answerOptions").isEmpty() && "EXACT".equals(config.path("acceptedMatchMode").asText("EXACT")) && "EXACT".equals(config.path("declinedMatchMode").asText("EXACT")) && accepted.stream().anyMatch(declined::contains)) result.getErrors().add("对话步骤确认与拒绝回答不能重复：" + nodeId);
            if (config.path("maxRetries").asInt(2) < 1 || config.path("maxRetries").asInt(2) > 10) result.getErrors().add("对话步骤澄清次数应为 1 到 10：" + nodeId);
        }
        String playbackFailureAction = config.path("playbackFailureAction").asText("HANGUP");
        if (!Set.of("HANGUP", "TRANSFER_QUEUE").contains(playbackFailureAction)) {
            result.getErrors().add("停播失败处置只能选择转技能组或挂断：" + nodeId);
        }
        if ("TRANSFER_QUEUE".equals(playbackFailureAction) && config.path("playbackFailureQueueCode").asText("").isBlank()) {
            result.getErrors().add("停播失败转人工未选择技能组：" + nodeId);
        }
        if ("TEMPLATE_REPLY".equals(type) && config.path("text").asText("").isBlank()) {
            result.getErrors().add("模板回复节点未填写回复内容：" + nodeId);
        }
        if ("PLAY_MEDIA".equals(type) && !config.path("mediaId").asText("").matches("^[0-9]{1,20}$")) {
            result.getErrors().add("播放声音媒体节点未选择有效媒体：" + nodeId);
        }
        if ("INTENT_ROUTE".equals(type) && configuredIntentCodes(config).isEmpty()) {
            result.getErrors().add("意图判断节点至少需要选择一个意图：" + nodeId);
        }
        if ("INTENT_ROUTE".equals(type)) validateIntentFallbackConfig(nodeId, config, result);
        if ("CONDITION".equals(type)) {
            if (config.path("variable").asText("").isBlank()) result.getErrors().add("条件判断节点未选择判断字段：" + nodeId);
            String operator = config.path("operator").asText("");
            if (!CONDITION_OPERATORS.contains(operator)) result.getErrors().add("条件判断节点未选择有效判断方式：" + nodeId);
            if (!Set.of("EMPTY", "NOT_EMPTY").contains(operator) && config.path("compareValue").asText("").isBlank()) {
                result.getErrors().add("条件判断节点未填写比较值：" + nodeId);
            }
        }
        if ("LOOP_LIMIT".equals(type)) {
            int maximum = config.path("maxIterations").asInt(0);
            if (maximum < 1 || maximum > 20) {
                result.getErrors().add("次数限制节点的最大循环次数必须在 1 到 20 之间：" + nodeId);
            }
        }
        if ("SET_VARIABLE".equals(type)) {
            String key = config.path("key").asText("");
            if (key.isBlank()) result.getErrors().add("记录流程信息节点未选择记录内容：" + nodeId);
            else if (!customVariableKeys.contains(key)) result.getErrors().add("记录流程信息节点引用了不存在的流程信息：" + nodeId);
        }
        if ("CUSTOMER_QUERY".equals(type) && config.path("phoneTemplate").asText("").isBlank()) {
            result.getErrors().add("查询客户节点未配置查询号码：" + nodeId);
        }
        if ("SLOT_EXTRACT".equals(type) && !config.path("fields").isArray()) {
            result.getErrors().add("信息提取节点未选择提取字段：" + nodeId);
        } else if ("SLOT_EXTRACT".equals(type) && config.path("fields").isEmpty()) {
            result.getErrors().add("信息提取节点至少需要选择一个字段：" + nodeId);
        }
        if ("CUSTOMER_UPDATE".equals(type) && !config.path("fields").isArray()) {
            result.getErrors().add("更新客户节点未选择允许更新的字段：" + nodeId);
        } else if ("CUSTOMER_UPDATE".equals(type) && config.path("fields").isEmpty()) {
            result.getErrors().add("更新客户节点至少需要选择一个允许更新的字段：" + nodeId);
        }
        if (Set.of("TICKET_CREATE", "TICKET_DRAFT_PREPARE").contains(type)) {
            JsonNode mappings = config.path("fieldMappings");
            if (config.path("templateId").asLong(0) <= 0 || !mappings.isObject()) {
                result.getErrors().add("工单节点必须选择模板并配置字段映射：" + nodeId);
            } else if (java.util.stream.StreamSupport.stream(mappings.spliterator(), false)
                .anyMatch(value -> !value.isTextual() || value.asText().isBlank())) {
                result.getErrors().add("工单节点字段映射必须选择流程变量：" + nodeId);
            }
        }
        if ("TRANSFER_QUEUE".equals(type) && config.path("queueCode").asText("").isBlank()) {
            result.getErrors().add("转技能组节点未选择目标队列：" + nodeId);
        }
        if ("TRANSFER_EXTENSION".equals(type) && config.path("extension").asText("").isBlank()) {
            result.getErrors().add("转分机节点未填写目标分机：" + nodeId);
        }
        if ("TRANSFER_IVR".equals(type) && !config.path("ivrFlowId").asText("").matches("^[0-9]{1,20}$")) {
            result.getErrors().add("转 IVR 节点未填写有效的 IVR 流程 ID：" + nodeId);
        }
        if ("AUTO_OUTBOUND_WRITEBACK".equals(type)
            && !OUTBOUND_RESULT_CODES.contains(config.path("resultCode").asText(""))
            && !org.dromara.ai.workflow.AiWorkflowTicketCallbackResults.contains(config.path("resultCode").asText(""))) {
            result.getErrors().add("外呼回写节点未选择有效外呼结果：" + nodeId);
        }
    }

    private Set<String> configuredIntentCodes(JsonNode config) {
        JsonNode codes = config.path("intentCodes");
        if (!codes.isArray()) return Set.of();
        Set<String> result = new HashSet<>();
        codes.forEach(item -> {
            String code = item.asText("").trim();
            if (!code.isEmpty()) result.add(code);
        });
        return result;
    }

    private String requiredIntentFallbackBranch(JsonNode config) {
        String mode = config.path("fallbackMode").asText("EDGE");
        if (Set.of("FIXED_RETRY", "AI_RETRY").contains(mode)) {
            String action = config.path("retryLimitAction").asText("CONTINUE");
            if (!Set.of("EDGE", "CONTINUE").contains(action)) return null;
            return "EDGE".equals(action) ? "FALLBACK" : "CONTINUE";
        }
        return Set.of("FIXED_CONTINUE", "AI_CONTINUE").contains(mode) ? "CONTINUE" : "FALLBACK";
    }

    private JsonNode effectiveIntentConfig(JsonNode nodeConfig, JsonNode commonConfig) {
        if (!"INHERIT".equals(nodeConfig.path("fallbackMode").asText("EDGE"))) return nodeConfig;
        ObjectNode effective = commonConfig.isObject()
            ? ((ObjectNode) commonConfig).deepCopy() : OBJECT_MAPPER.createObjectNode();
        if (!effective.hasNonNull("fallbackMode")) effective.put("fallbackMode", "EDGE");
        if (nodeConfig.has("intentCodes")) effective.set("intentCodes", nodeConfig.path("intentCodes"));
        return effective;
    }

    private void validateIntentFallbackConfig(String owner, JsonNode config, AiWorkflowValidationResponse result) {
        String mode = config.path("fallbackMode").asText("EDGE");
        if (!Set.of("EDGE", "FIXED_RETRY", "AI_RETRY", "FIXED_CONTINUE", "AI_CONTINUE").contains(mode)) {
            result.getErrors().add(owner + "选择了无效的未命中处理方式");
        }
        if (Set.of("FIXED_RETRY", "FIXED_CONTINUE").contains(mode)
            && config.path("fallbackText").asText("").isBlank()) {
            result.getErrors().add(owner + "未填写未命中回复话术");
        }
        if (!Set.of("FIXED_RETRY", "AI_RETRY").contains(mode)) return;
        int maxRetries = config.path("maxRetries").asInt(2);
        if (maxRetries < 1 || maxRetries > 10) {
            result.getErrors().add(owner + "的最大重试次数必须在 1 到 10 之间");
        }
        String action = config.path("retryLimitAction").asText("CONTINUE");
        if (!Set.of("EDGE", "CONTINUE", "TRANSFER_QUEUE", "TRANSFER_EXTENSION", "HANGUP", "END").contains(action)) {
            result.getErrors().add(owner + "选择了无效的重试上限处理方式");
        }
        if ("TRANSFER_QUEUE".equals(action) && config.path("limitQueueCode").asText("").isBlank()) {
            result.getErrors().add(owner + "达到上限后转技能组，但未选择目标技能组");
        }
        if ("TRANSFER_EXTENSION".equals(action) && config.path("limitExtension").asText("").isBlank()) {
            result.getErrors().add(owner + "达到上限后转分机，但未填写目标分机");
        }
    }

    private Set<String> reachable(String start, Map<String, Set<String>> outgoing) {
        Set<String> visited = new HashSet<>();
        ArrayDeque<String> queue = new ArrayDeque<>();
        queue.add(start);
        while (!queue.isEmpty()) {
            String current = queue.removeFirst();
            if (!visited.add(current)) continue;
            queue.addAll(outgoing.getOrDefault(current, Set.of()));
        }
        return visited;
    }

    private boolean hasCycle(String node, Map<String, Set<String>> outgoing, Set<String> visiting, Set<String> visited) {
        if (visiting.contains(node)) return true;
        if (visited.contains(node)) return false;
        visiting.add(node);
        for (String target : outgoing.getOrDefault(node, Set.of())) {
            if (hasCycle(target, outgoing, visiting, visited)) return true;
        }
        visiting.remove(node);
        visited.add(node);
        return false;
    }

    private Map<String, Set<String>> outgoingWithoutControlledLoopEdges(JsonNode edgesNode, Map<String, JsonNode> nodes) {
        Map<String, Set<String>> result = new HashMap<>();
        for (JsonNode edge : edgesNode) {
            String source = edge.path("source").asText();
            String target = edge.path("target").asText();
            if (!nodes.containsKey(source) || !nodes.containsKey(target)) continue;
            String sourceType = nodes.get(source).path("type").asText();
            String condition = edge.path("condition").asText("").trim();
            if ("LOOP_LIMIT".equals(sourceType) && "CONTINUE".equals(condition)) continue;
            result.computeIfAbsent(source, key -> new HashSet<>()).add(target);
        }
        return result;
    }

    private JsonNode parseDefinition(String definitionJson) {
        try {
            JsonNode root = OBJECT_MAPPER.readTree(definitionJson);
            if (root == null || !root.isObject()) throw new ServiceException("AI 编排定义必须是 JSON 对象");
            return root;
        } catch (ServiceException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new ServiceException("AI 编排定义 JSON 无效：" + exception.getMessage());
        }
    }

    private String normalizeDefinition(JsonNode definition) {
        try {
            return OBJECT_MAPPER.writeValueAsString(definition);
        } catch (Exception exception) {
            throw new ServiceException("AI 编排定义 JSON 序列化失败：" + exception.getMessage());
        }
    }

    private void validateRequest(AiWorkflowRequest request) {
        if (!SCENE_TYPES.contains(request.getSceneType())) throw new ServiceException("不支持的 AI 编排场景");
    }

    private void ensureCode(String code, Long excludedId) {
        long count = workflowMapper.selectCount(new LambdaQueryWrapper<AiWorkflow>()
            .eq(AiWorkflow::getWorkflowCode, code.trim().toUpperCase())
            .ne(excludedId != null, AiWorkflow::getId, excludedId));
        if (count > 0) throw new ServiceException("AI 编排编码已存在");
    }

    private void fill(AiWorkflow workflow, AiWorkflowRequest request) {
        if (workflow.getId() != null && (SubflowReturnNodeHandler.SCENE.equals(workflow.getSceneType())
            != SubflowReturnNodeHandler.SCENE.equals(request.getSceneType()))) {
            throw new ServiceException("独立流程与业务子流程不能互换，请新建流程");
        }
        workflow.setWorkflowCode(request.getWorkflowCode().trim().toUpperCase());
        workflow.setWorkflowName(request.getWorkflowName().trim());
        workflow.setSceneType(request.getSceneType());
        workflow.setDescription(request.getDescription());
        workflow.setEnabled(request.getEnabled());
    }

    private static String defaultDefinition(AiWorkflow workflow) {
        return SubflowReturnNodeHandler.SCENE.equals(workflow.getSceneType()) ? SUBFLOW_DEFAULT_DEFINITION : DEFAULT_DEFINITION;
    }

    private AiWorkflow requireWorkflow(Long id) {
        AiWorkflow workflow = workflowMapper.selectById(id);
        if (workflow == null) throw new ServiceException("AI 编排不存在");
        return workflow;
    }

    private AiWorkflow requireWorkflowForUpdate(Long id) {
        AiWorkflow workflow = workflowMapper.selectOne(new LambdaQueryWrapper<AiWorkflow>()
            .eq(AiWorkflow::getId, id).last("FOR UPDATE"));
        if (workflow == null) throw new ServiceException("AI 编排不存在");
        return workflow;
    }

    private AiWorkflowVersion publishedSnapshot(Long workflowId, Integer versionNo) {
        AiWorkflowVersion version = versionMapper.selectOne(new LambdaQueryWrapper<AiWorkflowVersion>()
            .eq(AiWorkflowVersion::getWorkflowId, workflowId).eq(AiWorkflowVersion::getVersionNo, versionNo)
            .in(AiWorkflowVersion::getStatus, "PUBLISHED", "ARCHIVED"));
        if (version == null) throw new ServiceException("AI 编排历史发布版本不存在");
        return version;
    }

    private int nextVersionNo(Long workflowId) {
        return workflowVersions(workflowId).stream().mapToInt(AiWorkflowVersion::getVersionNo).max().orElse(0) + 1;
    }

    private AiAgent requireAgent(Long id) {
        AiAgent agent = agentMapper.selectById(id);
        if (agent == null) throw new ServiceException("AI 助手不存在");
        return agent;
    }

    private AiWorkflowVersion currentDraft(Long workflowId) {
        return versionMapper.selectOne(new LambdaQueryWrapper<AiWorkflowVersion>()
            .eq(AiWorkflowVersion::getWorkflowId, workflowId).eq(AiWorkflowVersion::getStatus, "DRAFT")
            .orderByDesc(AiWorkflowVersion::getVersionNo).last("LIMIT 1"));
    }

    private List<AiWorkflowVersion> workflowVersions(Long workflowId) {
        return versionMapper.selectList(new LambdaQueryWrapper<AiWorkflowVersion>()
            .eq(AiWorkflowVersion::getWorkflowId, workflowId).orderByDesc(AiWorkflowVersion::getVersionNo));
    }

    private int bindingCount(Long workflowId) {
        return Math.toIntExact(bindingMapper.selectCount(new LambdaQueryWrapper<AiAgentWorkflowBinding>()
            .eq(AiAgentWorkflowBinding::getWorkflowId, workflowId)));
    }

    private AiWorkflowResponse response(AiWorkflow workflow, List<AiWorkflowVersion> versions, int bindingCount) {
        AiWorkflowVersion draft = versions.stream().filter(item -> "DRAFT".equals(item.getStatus())).findFirst().orElse(null);
        AiWorkflowVersion published = versions.stream().filter(item -> Objects.equals(item.getId(), workflow.getCurrentPublishedVersionId()))
            .findFirst().orElse(null);
        AiWorkflowResponse response = new AiWorkflowResponse();
        response.setId(workflow.getId());
        response.setWorkflowCode(workflow.getWorkflowCode());
        response.setWorkflowName(workflow.getWorkflowName());
        response.setSceneType(workflow.getSceneType());
        response.setDescription(workflow.getDescription());
        response.setEnabled(workflow.getEnabled());
        response.setVersion(workflow.getVersion());
        response.setDraftVersionId(draft == null ? null : draft.getId());
        response.setDraftVersionNo(draft == null ? null : draft.getVersionNo());
        response.setPublishedVersionId(published == null ? null : published.getId());
        response.setPublishedVersionNo(published == null ? null : published.getVersionNo());
        response.setBindingCount(bindingCount);
        response.setUpdateTime(workflow.getUpdateTime());
        return response;
    }

    private AiWorkflowVersionResponse versionResponse(AiWorkflowVersion version) {
        AiWorkflowVersionResponse response = new AiWorkflowVersionResponse();
        response.setId(version.getId());
        response.setWorkflowId(version.getWorkflowId());
        response.setVersionNo(version.getVersionNo());
        response.setVersionName(version.getVersionName());
        response.setStatus(version.getStatus());
        response.setDefinitionJson(version.getDefinitionJson());
        response.setDefinitionHash(version.getDefinitionHash());
        response.setPublishedBy(version.getPublishedBy());
        response.setPublishedAt(version.getPublishedAt());
        response.setCreateTime(version.getCreateTime());
        response.setUpdateTime(version.getUpdateTime());
        return response;
    }

    private AiAgentWorkflowBindingResponse bindingResponse(AiAgentWorkflowBinding binding, AiWorkflow workflow,
                                                           AiWorkflowVersion version) {
        AiAgentWorkflowBindingResponse response = new AiAgentWorkflowBindingResponse();
        response.setId(binding.getId());
        response.setAiAgentId(binding.getAiAgentId());
        response.setSceneType(binding.getSceneType());
        response.setWorkflowId(binding.getWorkflowId());
        response.setWorkflowName(workflow == null ? null : workflow.getWorkflowName());
        response.setWorkflowVersionId(binding.getWorkflowVersionId());
        response.setWorkflowVersionNo(version == null ? null : version.getVersionNo());
        response.setFallbackAction(binding.getFallbackAction());
        response.setEnabled(binding.getEnabled());
        return response;
    }
}
