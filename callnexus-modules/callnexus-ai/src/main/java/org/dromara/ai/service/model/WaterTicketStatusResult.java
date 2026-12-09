package org.dromara.ai.service.model;

/** 工单状态查询（兜底）结果。 */
public record WaterTicketStatusResult(
    boolean ok,
    String ticketNo,
    String externalTicketNo,
    String status,
    String signDept,
    String handleResult,
    String speakableSummary,
    String message
) {
}
