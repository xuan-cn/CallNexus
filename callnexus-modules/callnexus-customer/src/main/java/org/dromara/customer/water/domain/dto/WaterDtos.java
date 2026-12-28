package org.dromara.customer.water.domain.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 供水对接 API */
public final class WaterDtos {
    private WaterDtos() {
    }

    @Data
    public static class EndpointConfig {
        private String key;
        private String name;
        private Boolean enabled = true;
        private String path;
        private String direction;
        /** 独占绑定平台 code；空则回退全局 baseUrl/auth */
        private String platformCode;
    }

    @Data
    public static class PlatformConfig {
        private String code;
        private String name;
        private Boolean enabled = true;
        private String baseUrl;
        private Integer timeoutMs;
        /** NONE | BEARER | API_KEY | BASIC | PASSWORD_LOGIN */
        private String authType;
        private String authSecret;
        private Boolean authSecretSet;
        private String username;
        private String password;
        private Boolean passwordSet;
        private String tokenUrl;
        private String remark;
    }

    @Data
    public static class ConfigView {
        private String mode;
        private String baseUrl;
        private Integer timeoutMs;
        private String authType;
        /** 脱敏展示；更新时传明文或空表示不改 */
        private String authSecret;
        private Boolean authSecretSet;
        private String callbackSecret;
        private Boolean callbackSecretSet;
        private List<PlatformConfig> platforms = new ArrayList<>();
        private List<EndpointConfig> endpoints = new ArrayList<>();
        /** 12345/媒体等强制转人工识别规则 */
        private List<ForceHumanRule> forceHumanRules = new ArrayList<>();
        private String updatedAt;
    }

    @Data
    public static class ConfigSaveRequest {
        @NotBlank
        private String mode;
        private String baseUrl;
        @NotNull
        private Integer timeoutMs;
        @NotBlank
        private String authType;
        private String authSecret;
        private String callbackSecret;
        private List<PlatformConfig> platforms = new ArrayList<>();
        private List<EndpointConfig> endpoints = new ArrayList<>();
        private List<ForceHumanRule> forceHumanRules = new ArrayList<>();
    }

    /**
     * 匹配来电/被叫号码，识别强制转人工来源。
     * matchField: CALLER | CALLED | ANY；pattern 支持包含匹配或正则（以 regex: 开头）。
     * callSource: USER | GOV_12345 | MEDIA | DEPT
     */
    @Data
    public static class ForceHumanRule {
        private Boolean enabled = true;
        private String matchField = "ANY";
        private String pattern;
        private String callSource;
        private String label;
        private String hint;
    }

    /** 坐席弹屏转人工交接上下文 */
    @Data
    public static class CallHandoffContext {
        private String businessCallId;
        private String callerNumber;
        private String calledNumber;
        private String callSource;
        private String callSourceLabel;
        private Boolean forceHuman;
        private String forceHumanHint;
        private String transferReason;
        private String summary;
        private String sourceRefNo;
        private String suggestedBizCategory;
        private String suggestedBizTopic;
        private String suggestedDeptCode;
        private String suggestedDeptName;
        private String suggestedUrgency;
        private String accountNo;
        private Boolean fromAiTransfer;
        private Boolean hasAiConversation;
        private Integer conversationTurns;
        private Long draftId;
        private String draftTitle;
    }

    @Data
    public static class AccountByPhoneResult {
        private String phone;
        private String accountNo;
        /** 同一手机号命中的全部户号，去重后保留查询顺序 */
        private List<String> accountNos = new ArrayList<>();
    }

    @Data
    public static class AccountProfile {
        private String accountNo;
        private String accountName;
        private String address;
        private String region;
        private String reservedPhone;
    }

    @Data
    public static class BillingResult {
        private String accountNo;
        private String accountName;
        private String address;
        private String businessOffice;
        private String accountStatus;
        private String balance;
        private String currentAmountDue;
        private String billingPeriod;
        private String paymentDueDate;
        private Integer arrearsPeriods;
        private String arrearsTotal;
        private List<PaymentItem> recentPayments = new ArrayList<>();
        private String responseCode;
    }

    @Data
    public static class PaymentItem {
        private String period;
        private String amount;
        private String paidAt;
        private String status;
        private String payMode;
        private String balanceAfter;
    }

    /** 缴费记录查询结果（营收 /pay） */
    @Data
    public static class PayResult {
        private String accountNo;
        private List<PaymentItem> items = new ArrayList<>();
        private String responseCode;
        private String message;
    }

    /** 单期用水 */
    @Data
    public static class WaterUsageItem {
        private String period;
        private String lastRead;
        private String thisRead;
        private String usage;
        private String amountDue;
        private String settleStatus;
        private String accountName;
    }

    /** 用水信息查询结果（营收 /waterBill） */
    @Data
    public static class WaterUsageResult {
        private String accountNo;
        private List<WaterUsageItem> items = new ArrayList<>();
        private String responseCode;
        private String message;
    }

    @Data
    public static class OutageResult {
        private String accountNo;
        private Boolean hasOutage;
        private String outageType;
        private String reason;
        private String startTime;
        private String expectedRestoreTime;
        private String impactScope;
        private String emergencyWaterPoints;
        private String sourceUnit;
        /** INTERNAL | EXTERNAL */
        private String visibility;
        private String announceBody;
        private List<String> warmTips = new ArrayList<>();
        private Boolean published;
        /** 已复水时返回复水通知，hasOutage 为 false */
        private Boolean restored;
        private String restoredAt;
        private String restoreAnnounceBody;
        /** 已发布或已生效，但停水尚未开始 */
        private Boolean upcoming;
    }

    @Data
    public static class DepartmentNode {
        private String deptCode;
        private String deptName;
        private String parentDeptCode;
    }

    @Data
    public static class DepartmentSuggestRequest {
        private String bizCategory;
        private String bizTopic;
        private String address;
        private String district;
        private String accountNo;
        private String urgency;
        private String issueDescription;
        private String summary;
    }

    @Data
    public static class DepartmentSuggestResult {
        private String deptCode;
        private String deptName;
        private String reason;
        private List<DepartmentNode> alternatives = new ArrayList<>();
    }

    @Data
    public static class TicketPushRequest {
        @NotBlank
        private String ticketNo;
        private Long ticketId;
        private String callerNumber;
        private String accountNo;
        private String address;
        private String contactName;
        /** 片区/区域 → 对方 QY */
        private String district;
        /** USER | GOV_12345 | MEDIA | DEPT → 对方 LY */
        private String callSource;
        private String callSourceLabel;
        /** 来电时间 yyyy-MM-dd HH:mm:ss → LDSJ */
        private String callTime;
        /** 一级业务类别（如业务报修）→ WTLX */
        private String bizCategory;
        /** 二级业务主题（如管道故障）→ YWZT */
        private String bizTopic;
        @NotBlank
        private String issueDescription;
        private String urgency;
        private String suggestedDeptCode;
        private String suggestedDeptName;
        private String recordingUrl;
        private String pushedAt;
    }

    @Data
    public static class TicketPushResult {
        private Boolean accepted;
        private String externalTicketNo;
        private String message;
    }

    /**
     * 正式工单二次操作：催办 / 重发 / 终止 / 跟进（新诉求）。
     * 催办、重发、跟进均为子表追加，不改变原办理环节（终止除外）。
     */
    @Data
    public static class TicketSecondaryOpRequest {
        /** URGE | RESEND | TERMINATE | FOLLOW */
        @NotBlank
        private String opType;
        @NotBlank
        private String ticketNo;
        private Long ticketId;
        private String externalTicketNo;
        private String callerNumber;
        private String bizCategory;
        private String bizTopic;
        private String district;
        /** 重发改派时建议处置单位编码 */
        private String suggestedDeptCode;
        /** 重发改派时建议处置单位名称 */
        private String suggestedDeptName;
        @NotBlank
        private String content;
        private String operatedAt;
        private String operatorName;
        /** 终止接口 complete_id */
        private String operatorId;
    }

    @Data
    public static class TicketSecondaryOpResult {
        private Boolean accepted;
        private String message;
        private String externalOpNo;
    }

    /**
     * 二级/热线「更新状态」回调（对齐 SynOrderState 字段名，仅 URL 换成我方）。
     * responseID=工单编号，responseState=工单状态，responseUpdateTime=yyyyMMddHHmmss
     */
    @Data
    public static class HotlineSynOrderStateRequest {
        private String responseID;
        private String responseState;
        private String responseUpdateTime;
    }

    @Data
    public static class HotlineSynOrderStateResponse {
        /** 0 成功，非 0 失败 */
        private String code;
        private String msg;

        public static HotlineSynOrderStateResponse ok() {
            HotlineSynOrderStateResponse r = new HotlineSynOrderStateResponse();
            r.setCode("0");
            r.setMsg("成功");
            return r;
        }

        public static HotlineSynOrderStateResponse fail(String message) {
            HotlineSynOrderStateResponse r = new HotlineSynOrderStateResponse();
            r.setCode("1");
            r.setMsg(message == null || message.isBlank() ? "失败" : message);
            return r;
        }
    }

    @Data
    public static class DispatchStatusView {
        private String externalTicketNo;
        private String ticketNo;
        private Long ticketId;
        private String status;
        /** 未签收部门 */
        private String pendingSignDept;
        private String signDept;
        private String signPerson;
        private String signTime;
        /** 派工部门 */
        private String assignDept;
        private String assignTime;
        private String responsiblePerson;
        private String responsiblePhone;
        private String expectedArrivalTime;
        private String expectedArrivalNote;
        /** 预计进场系统时间 */
        private String expectedArrivalSystemTime;
        private String actualArrivalTime;
        private String actualArrivalSystemTime;
        private String eventCause;
        private String handleMeasure;
        private String handleResult;
        private String attachments;
        private String reportTime;
        private String reporter;
        private String arrivalOnTime;
        private String overtime;
        private String qualified;
        private String resent;
        private String terminated;
        private String urged;
        private String misjudged;
        private String closeTime;
        private String closer;
        private BigDecimal workHours;
        private String satisfaction;
        private String responsibility;
        private String userOpinion;
        private String remark;
        private String updatedAt;
        /** 二级办理跟进（含附件），对齐客户 PDF「跟进信息」 */
        private java.util.List<DispatchFollowUpItem> followUps;
    }

    @Data
    public static class DispatchFollowUpItem {
        private String content;
        private String operatedAt;
        private String operatorName;
        private String deptName;
        private String attachments;
    }

    @Data
    public static class ProbeRequest {
        @NotBlank
        private String apiKey;
        /** 试调入参，按接口不同传 phone/accountNo/ticketNo 等 */
        private Map<String, Object> params = new java.util.LinkedHashMap<>();
    }

    @Data
    public static class ProbeResult {
        private Boolean ok;
        private String mode;
        private String apiKey;
        private Integer elapsedMs;
        private String message;
        private Object request;
        private Object sample;
    }

    @Data
    public static class QueryContext {
        private String sourceCallId;
        private String phone;
        private String district;
    }
}
