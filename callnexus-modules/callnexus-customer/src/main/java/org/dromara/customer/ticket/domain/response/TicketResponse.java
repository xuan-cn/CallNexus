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
}
