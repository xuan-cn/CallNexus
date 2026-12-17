package org.dromara.ai.event;

/**
 * 智能体工单草稿进入待审核时的站内通知（事务提交后广播）。
 */
public record AiTicketDraftReadyNoticeEvent(
    Long draftId,
    String title,
    String callerNumber,
    String status,
    Integer version,
    String sourceCallId
) {
}
