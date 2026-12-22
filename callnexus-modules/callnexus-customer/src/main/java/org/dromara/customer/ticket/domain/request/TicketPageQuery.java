package org.dromara.customer.ticket.domain.request;

import lombok.Data;
import org.dromara.customer.ticket.domain.TicketStatus;
import org.dromara.customer.ticket.domain.TicketDeadlineStatus;
import org.dromara.customer.form.domain.request.DynamicFieldFilter;

import java.util.List;

@Data
public class TicketPageQuery {
    private Integer pageNum = 1;
    private Integer pageSize = 10;
    private String ticketNo;
    private String callerNumber;
    /** 来源业务通话号；一通通话可对应多张工单 */
    private String sourceCallId;
    private TicketStatus ticketStatus;
    private TicketDeadlineStatus deadlineStatus;
    private String urgencyCode;
    private Long templateId;
    /** formal | simple（含历史 feedback）| feedback；空/ALL=全部 */
    private String ticketKind;
    /** NONE|MANUAL|AI；回访列表可筛 */
    private String visitMode;
    /** NONE|PENDING|IN_PROGRESS|DONE|FAILED|INCOMPLETE */
    private String visitStatus;
    /** true=仅看需回访（MANUAL/AI） */
    private Boolean visitOnly;
    /** 创建时间起（含），格式 yyyy-MM-dd HH:mm:ss */
    private String createTimeBegin;
    /** 创建时间止（含），格式 yyyy-MM-dd HH:mm:ss */
    private String createTimeEnd;
    /** 业务类别（报表下钻） */
    private String bizCategory;
    /** 业务主题（报表下钻） */
    private String bizTopic;
    /** 片区 / 城区（报表下钻与列表筛选） */
    private String district;
    /** 标题、诉求、来电号码或表单内容关键字 */
    private String keyword;
    /** TERMINATED=已终止，RESENT=已重发 */
    private String handleState;
    /** 转办部门名称（报表下钻） */
    private String assignDeptName;
    /**
     * 办理路径：SECONDARY | INTERNAL；
     * 正式工单列表传 SECONDARY（含历史 NULL）；内部工单菜单传 INTERNAL
     */
    private String handlePath;
    /**
     * 来电来源：USER | GOV_12345 | MEDIA | DEPT | 模板自定义文案；
     * GOV / GOVERNMENT = 政府类（GOV_12345 / 12345 / 市政 / 政府）
     */
    private String callSource;
    /** true=仅智能体生成工单（sourceType 以 AI 开头或已绑 AI 坐席） */
    private Boolean aiSource;
    /**
     * 二级当前节点：未推送|待签收|已签收|派工|进场|处理中|上报|办结|终止；
     * READY_CLOSE_VISIT=上报及以后（可办结/回访）
     */
    private String dispatchStatus;
    private List<DynamicFieldFilter> dynamicFilters;
}
