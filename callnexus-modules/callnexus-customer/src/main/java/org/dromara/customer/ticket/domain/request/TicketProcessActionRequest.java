package org.dromara.customer.ticket.domain.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class TicketProcessActionRequest {
    /** URGE|RESEND|TERMINATE|REDISPATCH|FOLLOW|AUDIT|RETURN|MEDIA_CHECK|VISIT|SATISFACTION|EDIT */
    @NotBlank
    private String action;
    private String content;
    /** 审核：SECTION|DIRECTOR */
    private String auditLevel;
    /** 回传渠道：GOV_12345|MEDIA|OTHER */
    private String returnChannel;
    private String returnRefNo;
    private String returnContent;
    private Boolean mediaChecked;
    private String mediaCheckNote;
    /** NONE|MANUAL|AI */
    private String visitMode;
    private String satisfaction;
    private String customerOpinion;
    private String bizCategory;
    private String bizTopic;
    private String callReason;
    /** 再次来电号码（催办/重发/跟进/终止） */
    private String callerNumber;
    /** 片区（跟进新诉求） */
    private String district;
    /** 重发改派：建议处置单位编码 */
    private String suggestedDeptCode;
    /** 重发改派：建议处置单位名称；内部催办时表示催进部门 */
    private String suggestedDeptName;
    /** 催办/跟进附件 OSS ID，逗号分隔 */
    private String attachments;
    /** EDIT: 户号 */
    private String accountNo;
    /** EDIT: 联系人 */
    private String contactName;
    /** EDIT: 联系电话 */
    private String contactPhone;
    /** EDIT: 联系地址 */
    private String address;
    /** EDIT: 小区名称 */
    private String communityName;
    /** EDIT: 工单来源（表单值或系统来源码） */
    private String callSource;
    /** EDIT: 紧急程度 */
    private Long urgencyLevelId;
}
