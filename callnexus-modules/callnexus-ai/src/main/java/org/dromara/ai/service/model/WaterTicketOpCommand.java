package org.dromara.ai.service.model;

/**
 * 工单二次操作入参（催办/重发/终止/跟进）。
 * 路径分别走对接配置 ticketUrge / ticketResend / ticketTerminate / ticketFollow。
 */
public record WaterTicketOpCommand(
    String ticketNo,
    Long ticketId,
    String externalTicketNo,
    String callerNumber,
    String bizCategory,
    String bizTopic,
    String district,
    String suggestedDeptCode,
    String suggestedDeptName,
    String content,
    String operatorName
) {
}
