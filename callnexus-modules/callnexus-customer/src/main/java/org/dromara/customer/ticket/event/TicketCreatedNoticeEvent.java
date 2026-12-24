package org.dromara.customer.ticket.event;

/** In-app notice event after ticket create commit. */
public record TicketCreatedNoticeEvent(
    Long ticketId,
    String ticketNo,
    String ticketKind,
    String bizCategory,
    String bizTopic,
    String callSource,
    Long createBy,
    String sourceCallId
) {
}
