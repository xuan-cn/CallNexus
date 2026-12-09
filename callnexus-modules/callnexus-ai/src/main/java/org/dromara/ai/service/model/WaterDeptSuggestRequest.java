package org.dromara.ai.service.model;

/** 转办部门建议入参。 */
public record WaterDeptSuggestRequest(
    String bizCategory,
    String bizTopic,
    String address,
    String district,
    String accountNo,
    String urgency,
    String issueDescription,
    String summary
) {
}
