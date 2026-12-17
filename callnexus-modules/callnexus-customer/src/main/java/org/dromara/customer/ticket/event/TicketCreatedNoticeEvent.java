package org.dromara.customer.ticket.event;

/**
 * 工单创建成功后的站内通知事件（事务提交后广播）。
 */
public record TicketCreatedNoticeEvent(
    Long ticketId,
    String ticketNo,
    String ticketKind,
    String bizCategory,
    String bizTopic,
    String callSource,
    Long createBy
) {
}
