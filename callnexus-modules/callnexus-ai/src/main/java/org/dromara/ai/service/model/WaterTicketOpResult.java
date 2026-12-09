package org.dromara.ai.service.model;

/** 工单二次操作结果。 */
public record WaterTicketOpResult(
    boolean ok,
    boolean accepted,
    String opType,
    String ticketNo,
    String externalOpNo,
    String speakableSummary,
    String message
) {
}
