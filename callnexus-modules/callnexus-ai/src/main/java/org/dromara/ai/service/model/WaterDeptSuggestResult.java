package org.dromara.ai.service.model;

import java.util.List;

/** 转办部门建议结果。 */
public record WaterDeptSuggestResult(
    boolean ok,
    String deptCode,
    String deptName,
    String reason,
    String speakableSummary,
    String message,
    List<WaterDeptNode> alternatives
) {
}
