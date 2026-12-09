package org.dromara.ai.service.model;

/** 单期用水记录。 */
public record WaterUsageItem(
    String period,
    String lastRead,
    String thisRead,
    String usage,
    String amountDue,
    String settleStatus
) {
}
