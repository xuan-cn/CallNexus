package org.dromara.ai.event;

/** Notice when AI ticket draft is ready for review (after commit). */
public record AiTicketDraftReadyNoticeEvent(
    Long draftId,
    String title,
    String callerNumber,
    String status,
    Integer version,
    String sourceCallId
) {
}