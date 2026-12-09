package org.dromara.ai.service.model;

import java.util.List;

/**
 * 营收用水信息查询结果（供 AI 子流程消费，非持久化实体）。
 */
public record WaterUsageResult(
    boolean ok,
    String accountNo,
    String speakableSummary,
    String message,
    List<WaterUsageItem> items
) {
}
