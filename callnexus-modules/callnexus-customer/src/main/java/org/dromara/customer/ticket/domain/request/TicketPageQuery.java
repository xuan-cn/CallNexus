package org.dromara.customer.ticket.domain.request;

import lombok.Data;
import org.dromara.customer.ticket.domain.TicketStatus;
import org.dromara.customer.ticket.domain.TicketDeadlineStatus;
import org.dromara.customer.form.domain.request.DynamicFieldFilter;

import java.util.List;

@Data
public class TicketPageQuery {
    private Integer pageNum = 1;
    private Integer pageSize = 10;
    private String ticketNo;
    private String callerNumber;
    private TicketStatus ticketStatus;
    private TicketDeadlineStatus deadlineStatus;
    private String urgencyCode;
    private Long templateId;
    /** formal | simple | feedback；空表示全部 */
    private String ticketKind;
    private List<DynamicFieldFilter> dynamicFilters;
}
