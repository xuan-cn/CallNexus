package org.dromara.ai.service.model;

public record AiBusinessCapabilitySnapshot(String capabilityName, String triggerGuidance,
                                           String inputGuidance, String fallbackAction, Long bindingId) {
    public AiBusinessCapabilitySnapshot(String capabilityName, String triggerGuidance, String inputGuidance, String fallbackAction) {
        this(capabilityName, triggerGuidance, inputGuidance, fallbackAction, null);
    }
}
