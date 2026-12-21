package org.dromara.customer.ticket.event;

/** Re-read the committed ticket rather than learning a dispatch-time snapshot. */
public record TicketSampleRequested(String tenantId, Long ticketId) {}
