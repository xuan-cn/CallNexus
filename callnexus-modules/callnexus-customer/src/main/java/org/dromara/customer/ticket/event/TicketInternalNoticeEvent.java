package org.dromara.customer.ticket.event;

/** Internal ticket assignment to a department or an individual handler. */
public record TicketInternalNoticeEvent(
    String type,
    Long ticketId,
    String ticketNo,
    String assignDeptCode,
    String assignDeptName,
    Long internalHandlerId,
    String internalHandlerName,
    Long operatorId
) {
    public static final String ASSIGN_DEPT = "ASSIGN_DEPT";
    public static final String ASSIGN_HANDLER = "ASSIGN_HANDLER";
}
