package org.dromara.ai.domain.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

public record AiBusinessSubflowPreviewRequest(
    @NotNull Long workflowId,
    @NotBlank @Size(max = 120) String capabilityName,
    @NotBlank @Size(max = 2000) String triggerGuidance,
    @NotBlank @Size(max = 1000) String message,
    @NotBlank @Size(max = 128) String inputId,
    @Size(max = 64) String executionId,
    @Size(max = 128) String waitingToken,
    @Size(max = 8) List<@NotNull @Valid HistoryTurn> history
) {
    public record HistoryTurn(
        @NotBlank @Size(max = 1000) String input,
        @NotBlank @Size(max = 2000) String reply
    ) {}
}
