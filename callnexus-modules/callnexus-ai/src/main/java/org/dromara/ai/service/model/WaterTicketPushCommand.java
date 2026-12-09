package org.dromara.ai.service.model;

/** 二级工单推送入参。 */
public record WaterTicketPushCommand(
    String ticketNo,
    Long ticketId,
    String callerNumber,
    String accountNo,
    String address,
    String contactName,
    String bizCategory,
    String bizTopic,
    String issueDescription,
    String urgency,
    String suggestedDeptCode,
    String suggestedDeptName,
    String recordingUrl
) {
}
