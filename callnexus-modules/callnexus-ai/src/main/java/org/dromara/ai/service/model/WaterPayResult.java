package org.dromara.ai.service.model;

import java.util.List;

/**
 * 营收缴费记录查询结果（供 AI 子流程消费，非持久化实体）。
 */
public record WaterPayResult(
    boolean ok,
    String accountNo,
    String speakableSummary,
    String message,
    List<WaterPaymentItem> items
) {
}
