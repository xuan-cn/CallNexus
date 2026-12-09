package org.dromara.ai.service.model;

/** 单笔缴费记录。 */
public record WaterPaymentItem(
    String paidAt,
    String amount,
    String payType,
    String payMode,
    String balanceAfter
) {
}
