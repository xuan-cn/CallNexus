package org.dromara.customer.ticket.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.tenant.core.TenantEntity;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("cc_ticket_process_event")
public class TicketProcessEvent extends TenantEntity {
    @TableId
    private Long id;
    private Long ticketId;
    private String ticketNo;
    private String eventType;
    private String title;
    private String content;
    private String extraJson;
    private Long operatorId;
    private String operatorName;
}
