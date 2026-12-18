package org.dromara.customer.ticket.event;

/**
 * Internal ticket in-app notice after commit.
 * noticeType: ASSIGN_DEPT (to transfer department) | ASSIGN_HANDLER (to dispatched operator)
 */
public record TicketInternalNoticeEvent(
    String noticeType,
    Long ticketId,
    String ticketNo,
    String assignDeptCode,
    String assignDeptName,
    Long handlerUserId,
    String handlerUserName,
    Long operatorUserId
) {
    public static final String ASSIGN_DEPT = "ASSIGN_DEPT";
    public static final String ASSIGN_HANDLER = "ASSIGN_HANDLER";
}
