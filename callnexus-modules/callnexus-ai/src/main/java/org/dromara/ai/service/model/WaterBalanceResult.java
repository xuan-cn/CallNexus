package org.dromara.ai.service.model;

/**
 * 营收余额查询结果（供 AI 子流程消费，非持久化实体）。
 * 对应营收 GetUserBillInfo / billing，余额字段为 PREPAY_AMT。
 */
public record WaterBalanceResult(
    boolean ok,
    String accountNo,
    String accountName,
    String address,
    String balance,
    String arrearsTotal,
    String billingPeriod,
    String speakableSummary,
    String message
) {
}