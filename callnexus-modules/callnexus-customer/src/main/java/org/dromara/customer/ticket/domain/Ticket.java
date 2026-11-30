package org.dromara.customer.ticket.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.tenant.core.TenantEntity;

import java.util.Date;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("cc_ticket")
public class Ticket extends TenantEntity {
    @TableId
    private Long id;
    private String ticketNo;
    private TicketStatus ticketStatus;
    private Long urgencyLevelId;
    private String urgencyCode;
    private String urgencyName;
    private Integer urgencyWeight;
    private String urgencyColor;
    private Long customerId;
    private String callerNumber;
    private String sourceCallId;
    private String sourceType;
    private Long sourceDraftId;
    private Long aiAgentId;
    private Long templateId;
    /** formal=推二级, simple=直接办结 */
    private String ticketKind;
    private String bizCategory;
    private String bizTopic;
    private String district;
    private String accountNo;
    private String assignDeptCode;
    private String assignDeptName;
    private String externalTicketNo;
    private Boolean outageHit;
    /** USER | GOV_12345 | MEDIA | DEPT */
    private String callSource;
    private String sourceRefNo;
    private String callReason;
    /** NONE|PENDING|SECTION_PASS|DIRECTOR_PASS|RETURNED */
    private String auditStatus;
    /** NONE|PENDING|DONE */
    private String returnStatus;
    /** GOV_12345|MEDIA|OTHER */
    private String returnChannel;
    private String returnRefNo;
    private String returnContent;
    /** 媒体刊登核对 0/1 */
    private Integer mediaChecked;
    private String mediaCheckNote;
    /** NONE|MANUAL|AI */
    private String visitMode;
    private String aiSatisfaction;
    private String aiCustomerOpinion;
    private String workflowCode;
    private String processStatus;
    private Long flowInstanceId;
    private String currentNodeCode;
    private String currentNodeName;
    private Date submittedAt;
    private Date resolvedAt;
    private Date closedAt;
    private Integer resolutionLimitMinutes;
    private Date dueAt;
    private Date remindAt;
    private TicketDeadlineStatus deadlineStatus;
    private Date dueSoonRemindedAt;
    private Date overdueAt;
    private Date overdueRemindedAt;
    @Version
    private Integer version;
    @TableLogic
    private Boolean deleted;
}
