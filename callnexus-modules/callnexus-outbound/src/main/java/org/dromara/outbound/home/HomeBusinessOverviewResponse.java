package org.dromara.outbound.home;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

/**
 * 系统首页业务概览（客户 / 工单 / 话务）。
 */
@Data
public class HomeBusinessOverviewResponse {

    /** 客户总量 */
    private long customerTotal;
    /** 区间新增客户 */
    private long customerPeriodNew;
    /** 未分配客户 */
    private long customerUnassigned;

    /** 工单总量（当前存量） */
    private long ticketTotal;
    /** 简易工单（含历史 feedback） */
    private long ticketSimple;
    /** 正式工单（二级推送 + 内部本地合计） */
    private long ticketFormal;
    /** 正式·二级推送（管网） */
    private long ticketFormalSecondary;
    /** 正式·内部本地办理 */
    private long ticketFormalInternal;
    /** 政府/12345 来源工单 */
    private long ticketGov;
    /** 待处理 */
    private long ticketOpen;
    /** 处理中 */
    private long ticketProcessing;
    /** 已解决 */
    private long ticketResolved;
    /** 已关闭 */
    private long ticketClosed;
    /** 区间新建工单 */
    private long ticketPeriodNew;
    /** 待回访（已选人工/智能体且未完成） */
    private long ticketVisitPending;
    /** 待流转（正式单待处理，含未推送） */
    private long ticketFlowPending;
    /** 待办结（处理中） */
    private long ticketResolvePending;
    /**
     * 正式工单按「当前节点」存量（未推送→待签收→…→办结→终止）。
     * 与工单列表「当前节点」口径一致。
     */
    private List<TicketNodeCount> ticketNodes = new ArrayList<>();

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TicketNodeCount {
        /** 节点文案，如 未推送 / 待签收 / 上报 / 办结 */
        private String node;
        private long count;
    }

    /** 区间呼入 */
    private long inboundCount;
    /** 区间呼出 */
    private long outboundCount;
    /** 区间接通（已应答会话） */
    private long answeredCount;
    /** 接通率（接通 / 呼入，百分比整数） */
    private int answerRate;
    /** 区间人工接待（呼入已接通且有坐席） */
    private long agentAnswerCount;
    /** 区间自动回访（工单回访名单） */
    private long autoCallbackCount;

    /** 区间智能接听 / 智能体接待（AI 实时会话） */
    private long aiAnswerCount;
    /** 区间智能体生成工单 */
    private long aiTicketCount;
    /** 区间转人工 */
    private long aiTransferCount;

    /** 外呼任务名单总量 */
    private long outboundTaskTotal;
    /** 外呼任务已完成 */
    private long outboundTaskCompleted;
    /** 外呼完成率 */
    private int outboundCompletionRate;

    /** 未处理留言 */
    private long voicemailPending;
}
