package org.dromara.customer.ticket.domain.request;

import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.HashMap;
import java.util.Map;

@Data
public class CreateTicketRequest {
    private Long customerId;
    @Size(max = 256)
    private String title;
    @Size(max = 32)
    private String callerNumber;
    @Size(max = 64)
    private String sourceCallId;
    private Long templateId;
    private Long urgencyLevelId;
    private String sourceType;
    private Long sourceDraftId;
    private Long aiAgentId;
    /** formal | simple | feedback */
    private String ticketKind;
    /**
     * 回访方式：NONE|MANUAL|AI。
     * 咨询/简易工单：开启回访传 AI，关闭传 NONE。
     */
    private String visitMode;
    private String bizCategory;
    private String bizTopic;
    private String district;
    private String accountNo;
    private String assignDeptCode;
    private String assignDeptName;
    /**
     * SECONDARY | INTERNAL；空则按转办部门名自动判定（管网管理部→SECONDARY）
     */
    private String handlePath;
    private Boolean outageHit;
    /** USER | GOV_12345 | MEDIA | DEPT */
    private String callSource;
    private String sourceRefNo;
    private String callReason;
    private Map<String, Object> formData = new HashMap<>();
}
