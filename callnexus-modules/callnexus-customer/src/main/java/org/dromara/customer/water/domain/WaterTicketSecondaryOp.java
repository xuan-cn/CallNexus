package org.dromara.customer.water.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.tenant.core.TenantEntity;

import java.util.Date;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("cc_water_ticket_secondary_op")
public class WaterTicketSecondaryOp extends TenantEntity {
    @TableId
    private Long id;
    private Long ticketId;
    private String ticketNo;
    private String externalTicketNo;
    /** URGE | RESEND | TERMINATE | FOLLOW */
    private String opType;
    private String callerNumber;
    private String bizCategory;
    private String bizTopic;
    private String district;
    /** 重发改派时建议的转办部门编码 */
    private String suggestedDeptCode;
    /** 重发改派时建议的转办部门名称 */
    private String suggestedDeptName;
    private String content;
    /** LOCAL | SYNCED | FAILED */
    private String syncStatus;
    private String syncMessage;
    private Date syncedAt;
}
