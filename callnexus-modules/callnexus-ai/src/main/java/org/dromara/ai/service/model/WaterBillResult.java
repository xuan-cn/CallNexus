package org.dromara.ai.service.model;

import java.util.List;
import java.util.Map;

/**
 * 营收欠费查询结果（供 AI 子流程消费，非持久化实体）。
 */
public record WaterBillResult(
    boolean ok,
    String accountNo,
    String accountName,
    String balance,
    String arrearsTotal,
    Integer arrearsPeriods,
    String billingPeriod,
    String speakableSummary,
    String message,
    List<Map<String, Object>> rows
) {
}
