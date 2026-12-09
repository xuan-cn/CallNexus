package org.dromara.ai.service.model;

/**
 * 营收用户基础信息查询结果（供 AI 子流程消费，非持久化实体）。
 */
public record WaterUserInfoResult(
    boolean ok,
    String accountNo,
    String accountName,
    String address,
    String region,
    String reservedPhone,
    String accountStatus,
    String speakableSummary,
    String message
) {
}
