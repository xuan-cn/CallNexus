package org.dromara.ai.domain.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record AiAgentBusinessCapabilityRequest(
    @NotNull Long workflowVersionId,
    @NotBlank @Size(max = 120) String capabilityName,
    @NotBlank @Size(max = 2000) String triggerGuidance,
    @Size(max = 2000) String inputGuidance,
    @NotBlank @Pattern(regexp = "RETURN_TO_DIALOGUE|HANDOFF_REQUIRED") String fallbackAction,
    Boolean enabled
) {}
