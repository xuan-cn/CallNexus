package org.dromara.ai.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.tenant.core.TenantEntity;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("cc_ai_agent_business_capability")
public class AiAgentBusinessCapability extends TenantEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long aiAgentId;
    private Long workflowId;
    private Long workflowVersionId;
    private String capabilityName;
    private String triggerGuidance;
    private String inputGuidance;
    private String fallbackAction;
    private Boolean enabled;
}
