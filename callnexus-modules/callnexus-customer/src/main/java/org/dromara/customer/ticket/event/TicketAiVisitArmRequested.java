package org.dromara.customer.ticket.event;

/**
 * 工单办结后，若已分流为智能体回访，则请求自动外呼入队。
 */
public record TicketAiVisitArmRequested(String tenantId, Long ticketId) {
}
