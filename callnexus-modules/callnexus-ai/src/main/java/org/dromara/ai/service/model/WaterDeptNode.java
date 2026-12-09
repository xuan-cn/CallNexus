package org.dromara.ai.service.model;

/** 转办部门节点。 */
public record WaterDeptNode(
    String deptCode,
    String deptName,
    String parentDeptCode
) {
}
