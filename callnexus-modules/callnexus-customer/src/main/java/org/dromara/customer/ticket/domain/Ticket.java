package org.dromara.customer.ticket.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.tenant.core.TenantEntity;

import java.util.Date;

/**
 * 平台工单主表 cc_ticket。
 * 二级办理环节在 cc_water_ticket_dispatch.dispatch_status，按 ticket_id 关联。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("cc_ticket")
public class Ticket extends TenantEntity {

    /**
     * 主键
     */
    @TableId
    private Long id;

    /**
     * 工单编号
     */
    private String ticketNo;

    /**
     * 工单标题（可来自 AI 草稿标题）
     */
    private String title;

    /**
     * 工单状态：OPEN/PROCESSING/RESOLVED/CLOSED 等
     */
    private TicketStatus ticketStatus;

    /**
     * 【新增】紧急程度ID
     */
    private Long urgencyLevelId;

    /**
     * 【新增】紧急程度编码快照
     */
    private String urgencyCode;

    /**
     * 【新增】紧急程度名称快照（列表「紧急程度」）
     */
    private String urgencyName;

    /**
     * 【新增】紧急程度权重快照
     */
    private Integer urgencyWeight;

    /**
     * 【新增】紧急程度颜色快照
     */
    private String urgencyColor;

    /**
     * 客户ID
     */
    private Long customerId;

    /**
     * 来电号码
     */
    private String callerNumber;

    /**
     * 来源通话 businessCallId
     */
    private String sourceCallId;

    /**
     * 【新增】来源类型（如 AI / 人工建单）
     */
    private String sourceType;

    /**
     * 【新增】AI 填单草稿ID
     */
    private Long sourceDraftId;

    /**
     * 【新增】智能体ID
     */
    private Long aiAgentId;

    /**
     * 表单模板ID
     */
    private Long templateId;

    /**
     * 【新增】工单类型：formal=正式推二级，simple=简易办结（含信息反馈）；feedback=历史信息反馈，已并入 simple 查询
     */
    private String ticketKind;

    /**
     * 【新增】业务类型 / 一级业务类别（列表「业务类型」）
     */
    private String bizCategory;

    /**
     * 【新增】业务主题 / 二级主题（列表「业务主题」）
     */
    private String bizTopic;

    /**
     * 【新增】所属片区 / 区域
     */
    private String district;

    /**
     * 【新增】供水户号（列表「户号」）
     */
    private String accountNo;

    /**
     * 【新增】转办部门编码
     */
    private String assignDeptCode;

    /**
     * 【新增】转办部门名称（列表「转办部门」）
     */
    private String assignDeptName;

    /**
     * 办理路径：SECONDARY=推二级管网；INTERNAL=本系统内部节点
     */
    private String handlePath;

    /**
     * 【新增】客户二级系统工单号
     */
    private String externalTicketNo;

    /**
     * 【新增】建单时是否命中停水 0/1
     */
    private Boolean outageHit;

    /**
     * 【新增】工单来源：USER | GOV_12345 | MEDIA | DEPT
     */
    private String callSource;

    /**
     * 【新增】12345/媒体来源单号
     */
    private String sourceRefNo;

    /**
     * 【新增】问题描述 / 来电原因摘要
     */
    private String callReason;

    /**
     * 【新增】审核状态：NONE|PENDING|SECTION_PASS|DIRECTOR_PASS|RETURNED
     */
    private String auditStatus;

    /**
     * 【新增】回传状态：NONE|PENDING|DONE
     */
    private String returnStatus;

    /**
     * 【新增】回传渠道：GOV_12345|MEDIA|OTHER
     */
    private String returnChannel;

    /**
     * 【新增】回传单号
     */
    private String returnRefNo;

    /**
     * 【新增】回传内容
     */
    private String returnContent;

    /**
     * 【新增】媒体刊登核对 0/1
     */
    private Integer mediaChecked;

    /**
     * 【新增】媒体核对说明
     */
    private String mediaCheckNote;

    /**
     * 【新增】回访方式：NONE|MANUAL|AI
     */
    private String visitMode;

    /**
     * 【新增】回访状态：NONE暂不回访|PENDING待回访|IN_PROGRESS回访中|DONE已回访|FAILED回访失败|INCOMPLETE回访未完成
     */
    private String visitStatus;

    /**
     * 【新增】AI 满意度
     */
    private String aiSatisfaction;

    /**
     * 【新增】AI 客户意见
     */
    private String aiCustomerOpinion;

    /**
     * 【新增】创建工单时固化的流程编码
     */
    private String workflowCode;

    /**
     * 【新增】工作流状态：draft、waiting、back、finish 等
     */
    private String processStatus;

    /**
     * 【新增】工作流实例ID
     */
    private Long flowInstanceId;

    /**
     * 【新增】当前流程节点编码
     */
    private String currentNodeCode;

    /**
     * 【新增】当前流程节点名称
     */
    private String currentNodeName;

    /**
     * 【新增】提交时间
     */
    private Date submittedAt;

    /**
     * 【新增】办结/解决时间
     */
    private Date resolvedAt;

    /**
     * 【新增】关闭时间
     */
    private Date closedAt;

    /**
     * 【新增】时限快照（自然分钟）
     */
    private Integer resolutionLimitMinutes;

    /**
     * 【新增】应办结截止时间
     */
    private Date dueAt;

    /**
     * 【新增】即将超时提醒时间
     */
    private Date remindAt;

    /**
     * 【新增】时限状态：NORMAL/DUE_SOON/OVERDUE/COMPLETED 等
     */
    private TicketDeadlineStatus deadlineStatus;

    /**
     * 【新增】即将超时提醒已发送时间
     */
    private Date dueSoonRemindedAt;

    /**
     * 【新增】首次判定超时时间
     */
    private Date overdueAt;

    /**
     * 【新增】超时提醒已发送时间
     */
    private Date overdueRemindedAt;

    /**
     * 认领人用户ID（先进处理页自动占用）
     */
    private Long claimUserId;

    /**
     * 认领人姓名
     */
    private String claimUserName;

    /**
     * 认领时间
     */
    private Date claimAt;

    /**
     * 内部派工操作人用户ID
     */
    private Long internalHandlerId;

    /**
     * 内部派工操作人姓名
     */
    private String internalHandlerName;

    /**
     * 内部处理情况
     */
    private String handleResult;

    /**
     * 内部处理附件 OSS ID（逗号分隔）
     */
    private String handleAttachments;

    /** 内部处理中开始时间 */
    private Date processAt;
    /** 内部处理中负责人 */
    private String processPerson;
    /** 内部处理中负责人电话 */
    private String processPhone;
    /** 内部处理完毕时间 */
    private Date completeAt;
    /** 内部处理完毕负责人 */
    private String completePerson;
    /** 内部处理完毕负责人电话 */
    private String completePhone;
    /** 内部处理完毕说明 */
    private String completeNote;
    /** 内部处理完毕附件 OSS ID（逗号分隔） */
    private String completeAttachments;

    /**
     * 内部进场时间
     */
    private Date arrivalAt;

    /**
     * 内部进场情况
     */
    private String arrivalNote;

    /**
     * 内部进场附件 OSS ID（逗号分隔）
     */
    private String arrivalAttachments;
    /** 内部进场负责人 */
    private String arrivePerson;
    /** 内部进场负责人电话 */
    private String arrivePhone;

    /** 内部签收人 */
    private String signPerson;
    /** 内部签收人电话 */
    private String signPhone;
    /** 内部签收时间 */
    private Date signTime;
    /** 内部派工时间 */
    private Date assignTime;
    /** 内部责任人联系电话 */
    private String responsiblePhone;
    /** 内部预计进场时间 */
    private Date expectedArrivalAt;
    /** 内部预计进场系统时间 */
    private Date expectedArrivalSystemAt;
    /** 内部实际进场系统时间 */
    private Date actualArrivalSystemAt;
    /** 内部事件原因 */
    private String eventCause;
    /** 内部处理措施 */
    private String handleMeasure;
    /** 内部上报时间 */
    private Date reportTime;
    /** 内部上报人 */
    private String reporterName;
    /** 内部上报人电话 */
    private String reportPhone;
    /** 内部上报处理总结 */
    private String reportSummary;
    /** 内部：无需进场 */
    private Boolean skipArrival;
    /** 办结：进场及时/未及时/无需进场 */
    private String arrivalOnTime;
    /** 办结：超时判定 */
    private String overtimeFlag;
    /** 办结：合格判定 */
    private String qualifiedFlag;
    /** 办结：是否重发 */
    private String resentFlag;
    /** 办结：是否终止 */
    private String terminatedFlag;
    /** 办结：是否催办 */
    private String urgedFlag;
    /** 办结：误判 */
    private String misjudgedFlag;
    /** 办结：工时 */
    private java.math.BigDecimal workHours;
    /** 办结：满意度 */
    private String closeSatisfaction;
    /** 办结：责任方 */
    private String closeResponsibility;
    /** 办结：反馈意见 */
    private String closeUserOpinion;
    /** 办结：备注 */
    private String closeRemark;
    /** 办结人 */
    private String closerName;
    /** 办结人电话 */
    private String closerPhone;
    /** 派单人 */
    private String dispatchPerson;
    /** 派单人电话 */
    private String dispatchPhone;
    /** 派单时间 */
    private Date dispatchAt;

    /**
     * 乐观锁版本
     */
    @Version
    private Integer version;

    /**
     * 逻辑删除
     */
    @TableLogic
    private Boolean deleted;
}
