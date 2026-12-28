package org.dromara.customer.ticket.domain.response;

import lombok.Data;
import org.dromara.customer.ticket.domain.TicketStatus;

import java.time.LocalDateTime;
import java.util.Map;

@Data
public class TicketResponse {
    private Long id;
    private String ticketNo;
    private String title;
    private TicketStatus ticketStatus;
    private Long urgencyLevelId;
    private String urgencyCode;
    private String urgencyName;
    private Integer urgencyWeight;
    private String urgencyColor;
    private Long customerId;
    private String callerNumber;
    private String sourceCallId;
    /** AI_AUTO / AI_GUIDED / AI_REVIEW / AI_WORKFLOW 等；人工建单可为空 */
    private String sourceType;
    private Long sourceDraftId;
    private Long aiAgentId;
    private Long templateId;
    private String ticketKind;
    private String bizCategory;
    private String bizCategoryLabel;
    private String bizTopic;
    private String bizTopicLabel;
    private String district;
    private String accountNo;
    private String assignDeptCode;
    private String assignDeptName;
    private Long createBy;
    private Long createDept;
    /** SECONDARY | INTERNAL */
    private String handlePath;
    private String suggestedDeptName;
    private String externalTicketNo;
    /** 二级办理环节：待签收→已签收→派工→进场→处理中→上报→办结（或终止） */
    private String dispatchStatus;
    private Boolean outageHit;
    private String callSource;
    private String sourceRefNo;
    private String callReason;
    private String auditStatus;
    private String returnStatus;
    private String returnChannel;
    private String returnRefNo;
    private String returnContent;
    private Integer mediaChecked;
    private String mediaCheckNote;
    /** NONE|MANUAL|AI */
    private String visitMode;
    /** NONE|PENDING|IN_PROGRESS|DONE|FAILED|INCOMPLETE */
    private String visitStatus;
    private String aiSatisfaction;
    private String aiCustomerOpinion;
    private String workflowCode;
    private String processStatus;
    private Long flowInstanceId;
    private String currentNodeCode;
    private String currentNodeName;
    private LocalDateTime submittedAt;
    private LocalDateTime resolvedAt;
    private LocalDateTime closedAt;
    private Integer resolutionLimitMinutes;
    private LocalDateTime dueAt;
    private LocalDateTime remindAt;
    private org.dromara.customer.ticket.domain.TicketDeadlineStatus deadlineStatus;
    private Long remainingSeconds;
    private LocalDateTime createTime;
    /** 认领人用户ID */
    private Long claimUserId;
    /** 认领人姓名 */
    private String claimUserName;
    /** 认领时间 */
    private LocalDateTime claimAt;
    /** 当前登录用户是否为认领人 */
    private Boolean claimedByMe;
    /** 内部派工操作人用户ID */
    private Long internalHandlerId;
    /** 内部派工操作人姓名 */
    private String internalHandlerName;
    /** 内部处理情况 */
    private String handleResult;
    /** 内部处理附件 OSS ID（逗号分隔） */
    private String handleAttachments;
    private LocalDateTime processAt;
    private String processPerson;
    private String processPhone;
    private LocalDateTime completeAt;
    private String completePerson;
    private String completePhone;
    private String completeNote;
    private String completeAttachments;
    /** 内部进场时间 */
    private LocalDateTime arrivalAt;
    /** 内部进场情况 */
    private String arrivalNote;
    /** 内部进场附件 OSS ID（逗号分隔） */
    private String arrivalAttachments;
    private String arrivePerson;
    private String arrivePhone;
    private String signPerson;
    private String signPhone;
    private LocalDateTime signTime;
    private LocalDateTime assignTime;
    private String responsiblePhone;
    private LocalDateTime expectedArrivalAt;
    private LocalDateTime expectedArrivalSystemAt;
    private LocalDateTime actualArrivalSystemAt;
    private String eventCause;
    private String handleMeasure;
    private LocalDateTime reportTime;
    private String reporterName;
    private String reportPhone;
    private String reportSummary;
    /** 内部：无需进场 */
    private Boolean skipArrival;
    private String arrivalOnTime;
    private String overtimeFlag;
    private String qualifiedFlag;
    private String resentFlag;
    private String terminatedFlag;
    private String urgedFlag;
    private String misjudgedFlag;
    private java.math.BigDecimal workHours;
    private String closeSatisfaction;
    private String closeResponsibility;
    private String closeUserOpinion;
    private String closeRemark;
    private String closerName;
    private String closerPhone;
    private String dispatchPerson;
    private String dispatchPhone;
    private LocalDateTime dispatchAt;
    /** 内部办理跟进（对齐二级 PDF 跟进信息） */
    private java.util.List<InternalFollowUpItem> internalFollowUps;
    private Map<String, Object> formData;
    /**
     * 模板 fieldCode → 系统投影列（来自转派策略），详情兜底与下游读取用，禁止用中文名猜字段。
     */
    private FieldMapping fieldMapping;

    @lombok.Data
    @lombok.AllArgsConstructor
    @lombok.NoArgsConstructor
    public static class FieldMapping {
        private String categoryField;
        private String topicField;
        private String regionField;
        private String reasonField;
        private String accountField;
        private String phoneField;
    }

    @lombok.Data
    @lombok.AllArgsConstructor
    @lombok.NoArgsConstructor
    public static class InternalFollowUpItem {
        private String content;
        private String operatedAt;
        private String operatorName;
        private String deptName;
        private String attachments;
    }
}
