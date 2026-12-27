package org.dromara.ai.service.model;

import java.util.Map;

public record GuidedTurnDecision(Action action, String reply, Map<String, Object> updates, String ticketTitle, String ticketSummary,
                                 String confirmationQuote, String ticketKind, String capabilityId,
                                 String capabilityRequestQuote, Map<String, Object> capabilityFields,
                                 String askingField, boolean finishAfterReply, String businessPath) {
    public GuidedTurnDecision(Action action, String reply, Map<String, Object> updates, String ticketTitle, String ticketSummary,
                              String confirmationQuote, String ticketKind, String capabilityId,
                              String capabilityRequestQuote, Map<String, Object> capabilityFields, String askingField, boolean finishAfterReply) {
        this(action, reply, updates, ticketTitle, ticketSummary, confirmationQuote, ticketKind, capabilityId,
            capabilityRequestQuote, capabilityFields, askingField, finishAfterReply, null);
    }
    public GuidedTurnDecision(Action action, String reply, Map<String, Object> updates, String ticketTitle, String ticketSummary,
                              String confirmationQuote, String ticketKind, String capabilityId,
                              String capabilityRequestQuote, Map<String, Object> capabilityFields) {
        this(action, reply, updates, ticketTitle, ticketSummary, confirmationQuote, ticketKind, capabilityId,
            capabilityRequestQuote, capabilityFields, null, false);
    }
    public GuidedTurnDecision(Action action, String reply, Map<String, Object> updates, String ticketTitle, String ticketSummary,
                              String confirmationQuote, String ticketKind) {
        this(action, reply, updates, ticketTitle, ticketSummary, confirmationQuote, ticketKind, null, null, null);
    }

    public enum Action {
        CHAT, COLLECT, CONFIRM_FIELDS, ACCEPT_CONFIRMATION, CANCEL, TRANSFER, START_CAPABILITY,
        ASK_CAPABILITY_CONFIRMATION, ACCEPT_CAPABILITY, REJECT_CAPABILITY, REASK_CAPABILITY, CHECK_MORE, END_CALL
    }

    public record Capability(String id, String name, String triggerGuidance, String inputGuidance, Map<String, String> fields) {}
}
