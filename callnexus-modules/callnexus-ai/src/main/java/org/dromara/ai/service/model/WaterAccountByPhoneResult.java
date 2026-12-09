package org.dromara.ai.service.model;

/** 手机号查户号结果（供 AI/业务调用，非持久化实体）。 */
public record WaterAccountByPhoneResult(
    boolean ok,
    String phone,
    String accountNo,
    String speakableSummary,
    String message
) {
}
