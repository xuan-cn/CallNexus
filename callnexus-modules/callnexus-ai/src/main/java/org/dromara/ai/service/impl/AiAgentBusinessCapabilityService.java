package org.dromara.ai.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.dromara.ai.domain.AiAgent;
import org.dromara.ai.domain.AiAgentBusinessCapability;
import org.dromara.ai.domain.AiWorkflow;
import org.dromara.ai.domain.AiWorkflowVersion;
import org.dromara.ai.domain.request.AiAgentBusinessCapabilityRequest;
import org.dromara.ai.mapper.AiAgentBusinessCapabilityMapper;
import org.dromara.ai.mapper.AiAgentMapper;
import org.dromara.ai.mapper.AiWorkflowMapper;
import org.dromara.ai.mapper.AiWorkflowVersionMapper;
import org.dromara.ai.workflow.handler.SubflowReturnNodeHandler;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.List;

@Service
@RequiredArgsConstructor
public class AiAgentBusinessCapabilityService {
    private static final int MAX_CAPABILITIES = 10;
    private final AiAgentBusinessCapabilityMapper bindings;
    private final AiAgentMapper agents;
    private final AiWorkflowMapper workflows;
    private final AiWorkflowVersionMapper versions;

    public record Config(Long id, Long workflowId, Long workflowVersionId, Integer workflowVersionNo, String workflowName,
                         String capabilityName, String triggerGuidance, String inputGuidance,
                         String fallbackAction, boolean enabled) {}

    public List<Config> list(Long agentId) {
        if (agents.selectById(agentId) == null) throw new ServiceException("AI 助手不存在");
        return bindings.selectList(forAgent(agentId).orderByAsc(AiAgentBusinessCapability::getId)).stream().map(this::view).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public Config save(Long agentId, Long bindingId, AiAgentBusinessCapabilityRequest request) {
        lockAgent(agentId);
        var binding = bindingId == null ? null : ownedBinding(agentId, bindingId);
        if (binding == null && bindings.selectCount(forAgent(agentId)) >= MAX_CAPABILITIES) {
            throw new ServiceException("每个助手最多配置 " + MAX_CAPABILITIES + " 项业务能力");
        }
        String name = request.capabilityName().strip();
        if (bindings.selectCount(forAgent(agentId).eq(AiAgentBusinessCapability::getCapabilityName, name)
            .ne(bindingId != null, AiAgentBusinessCapability::getId, bindingId)) > 0) {
            throw new ServiceException("当前助手已有同名业务能力");
        }
        var version = versions.selectById(request.workflowVersionId());
        if (version == null) throw new ServiceException("子流程版本不存在");
        var workflow = workflows.selectOne(new LambdaQueryWrapper<AiWorkflow>()
            .eq(AiWorkflow::getId, version.getWorkflowId()).last("FOR UPDATE"));
        if (workflow == null || !SubflowReturnNodeHandler.SCENE.equals(workflow.getSceneType())) {
            throw new ServiceException("业务能力只能绑定业务子流程");
        }
        version = versions.selectById(request.workflowVersionId());
        if (!isPublishedSnapshot(version, workflow.getId())) {
            throw new ServiceException("业务能力只能绑定已发布的子流程版本，不能绑定草稿");
        }
        boolean enabled = Boolean.TRUE.equals(request.enabled());
        if (enabled && !Boolean.TRUE.equals(workflow.getEnabled())) throw new ServiceException("请先启用绑定的业务子流程");
        boolean insert = binding == null;
        if (insert) {
            binding = new AiAgentBusinessCapability();
            binding.setAiAgentId(agentId);
        }
        binding.setWorkflowId(workflow.getId());
        binding.setWorkflowVersionId(version.getId());
        binding.setCapabilityName(name);
        binding.setTriggerGuidance(request.triggerGuidance().strip());
        binding.setInputGuidance(Objects.toString(request.inputGuidance(), "").strip());
        binding.setFallbackAction(request.fallbackAction());
        binding.setEnabled(enabled);
        if (insert) bindings.insert(binding); else bindings.updateById(binding);
        return view(binding);
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(Long agentId, Long bindingId) {
        lockAgent(agentId);
        bindings.delete(forAgent(agentId).eq(AiAgentBusinessCapability::getId, bindingId));
    }

    private AiAgentBusinessCapability ownedBinding(Long agentId, Long id) {
        var binding = bindings.selectOne(forAgent(agentId).eq(AiAgentBusinessCapability::getId, id));
        if (binding == null) throw new ServiceException("业务能力不存在或不属于当前助手");
        return binding;
    }

    static LambdaQueryWrapper<AiAgentBusinessCapability> forAgent(Long agentId) {
        return new LambdaQueryWrapper<AiAgentBusinessCapability>().eq(AiAgentBusinessCapability::getAiAgentId, agentId);
    }

    public static boolean isPublishedSnapshot(AiWorkflowVersion version, Long workflowId) {
        return version != null && Objects.equals(version.getWorkflowId(), workflowId)
            && ("PUBLISHED".equals(version.getStatus()) || "ARCHIVED".equals(version.getStatus()) && version.getPublishedAt() != null);
    }

    private void lockAgent(Long agentId) {
        if (agents.selectOne(new LambdaQueryWrapper<AiAgent>().eq(AiAgent::getId, agentId).last("FOR UPDATE")) == null) {
            throw new ServiceException("AI 助手不存在");
        }
    }

    private Config view(AiAgentBusinessCapability binding) {
        var workflow = workflows.selectById(binding.getWorkflowId());
        var version = versions.selectById(binding.getWorkflowVersionId());
        return new Config(binding.getId(), binding.getWorkflowId(), binding.getWorkflowVersionId(), version == null ? null : version.getVersionNo(),
            workflow == null ? null : workflow.getWorkflowName(), binding.getCapabilityName(), binding.getTriggerGuidance(),
            binding.getInputGuidance(), binding.getFallbackAction(), Boolean.TRUE.equals(binding.getEnabled()));
    }
}
