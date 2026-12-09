package org.dromara.ai.service.model;

/** 二级工单推送结果。 */
public record WaterTicketPushResult(
    boolean ok,
    boolean accepted,
    String ticketNo,
    String externalTicketNo,
    String speakableSummary,
    String message
) {
}
