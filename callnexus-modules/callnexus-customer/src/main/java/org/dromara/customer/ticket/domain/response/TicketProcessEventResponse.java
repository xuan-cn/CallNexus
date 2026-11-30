package org.dromara.customer.ticket.domain.response;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class TicketProcessEventResponse {
    private Long id;
    private Long ticketId;
    private String ticketNo;
    private String eventType;
    private String title;
    private String content;
    private String extraJson;
    private Long operatorId;
    private String operatorName;
    private LocalDateTime createTime;
}
