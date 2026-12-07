package org.dromara.ai.service.impl;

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
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("dev")
class AiAgentBusinessCapabilityServiceTest {
    @Test
    void onlyBindsPublishedSubflowsAndDefaultsToDisabled() {
        var bindings = mock(AiAgentBusinessCapabilityMapper.class);
        var agents = mock(AiAgentMapper.class);
        var workflows = mock(AiWorkflowMapper.class);
        var versions = mock(AiWorkflowVersionMapper.class);
        var service = new AiAgentBusinessCapabilityService(bindings, agents, workflows, versions);
        var workflow = new AiWorkflow();
        workflow.setId(2L);
        workflow.setEnabled(true);
        workflow.setSceneType(SubflowReturnNodeHandler.SCENE);
        var version = new AiWorkflowVersion();
        version.setId(3L);
        version.setVersionNo(1);
        version.setWorkflowId(2L);
        version.setStatus("DRAFT");
        when(agents.selectOne(any())).thenReturn(new AiAgent());
        when(workflows.selectOne(any())).thenReturn(workflow);
        when(workflows.selectById(2L)).thenReturn(workflow);
        when(versions.selectById(3L)).thenReturn(version);
        var form = new AiAgentBusinessCapabilityRequest(3L, "  能力名称  ", "触发条件", null, "RETURN_TO_DIALOGUE", null);

        assertThatThrownBy(() -> service.save(1L, null, form)).hasMessageContaining("不能绑定草稿");
        version.setStatus("ARCHIVED");
        assertThatThrownBy(() -> service.save(1L, null, form)).hasMessageContaining("不能绑定草稿");
        version.setPublishedAt(LocalDateTime.now());
        var saved = service.save(1L, null, form);
        assertThat(saved.workflowVersionId()).isEqualTo(3L);
        assertThat(saved.workflowVersionNo()).isEqualTo(1);
        assertThat(saved.enabled()).isFalse();
        var stored = ArgumentCaptor.forClass(AiAgentBusinessCapability.class);
        verify(bindings).insert(stored.capture());
        assertThat(stored.getValue().getAiAgentId()).isEqualTo(1L);
        assertThat(stored.getValue().getCapabilityName()).isEqualTo("能力名称");
        assertThatThrownBy(() -> service.save(1L, 99L, form)).hasMessageContaining("不属于当前助手");
    }
}
