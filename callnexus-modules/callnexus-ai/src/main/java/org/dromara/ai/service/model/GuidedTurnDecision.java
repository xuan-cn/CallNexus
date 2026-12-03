package org.dromara.ai.service.model;

import java.util.Map;

public record GuidedTurnDecision(Action action, String reply, Map<String, Object> updates, String ticketTitle, String ticketSummary,
                                 String confirmationQuote, String ticketKind) {
    public enum Action { CHAT, COLLECT, CONFIRM_FIELDS, ACCEPT_CONFIRMATION, CANCEL, TRANSFER }
}
