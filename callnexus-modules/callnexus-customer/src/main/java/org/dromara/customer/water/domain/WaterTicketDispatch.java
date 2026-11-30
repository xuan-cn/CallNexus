package org.dromara.customer.water.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.tenant.core.TenantEntity;

import java.math.BigDecimal;
import java.util.Date;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("cc_water_ticket_dispatch")
public class WaterTicketDispatch extends TenantEntity {
    @TableId
    private Long id;
    private Long ticketId;
    private String ticketNo;
    private String externalTicketNo;
    private String dispatchStatus;
    private String signDept;
    private String signPerson;
    private Date signTime;
    private Date assignTime;
    private String responsiblePerson;
    private String responsiblePhone;
    private Date expectedArrivalTime;
    private String expectedArrivalNote;
    private Date actualArrivalTime;
    private Date actualArrivalSystemTime;
    private String eventCause;
    private String handleMeasure;
    private String handleResult;
    private String attachments;
    private Date reportTime;
    private String reporter;
    private String arrivalOnTime;
    private String overtime;
    private String qualified;
    private String resent;
    private String isTerminated;
    private String urged;
    private String misjudged;
    private Date closeTime;
    private String closer;
    private BigDecimal workHours;
    private String satisfaction;
    private String responsibility;
    private String userOpinion;
    private String remark;
    private Date pushedAt;
    private Date lastCallbackAt;
    private Date lastQueryAt;
    private String eventsJson;
    private String rawJson;
    @Version
    private Integer version;
    @TableLogic
    private Boolean deleted;
}
