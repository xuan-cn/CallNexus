package org.dromara.customer.water.domain.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class WaterVisitPolicyDtos {
    private WaterVisitPolicyDtos() {
    }

    @Data
    public static class ConditionItem {
        private String id;
        private String text;
        /** 添加人用户 ID */
        private Long createdBy;
        /** 添加人展示名 */
        private String createdByName;
        /** 添加时间 ISO-8601 */
        private String createdAt;
    }

    /** 全员可维护的分流条件（总开关仍在回访分流页控制） */
    @Data
    public static class ConditionsSaveRequest {
        private List<ConditionItem> conditions = new ArrayList<>();
    }

    @Data
    public static class PolicyView {
        private Boolean aiEnabled;
        /** 分流判定用智能体 */
        private Long aiAgentId;
        private List<ConditionItem> conditions = new ArrayList<>();
        /** 兼容旧字段 REPORT | RESOLVED */
        private String triggerStage;
        /** 二级触发分流节点，如：上报 */
        private String triggerStatus;
        /** 可选触发节点（来自二级流程常量） */
        private List<String> triggerStatusOptions = new ArrayList<>();
        /** @deprecated 兼容旧单字段 */
        private String judgeField;
        /** 分流判定主依据字段（可多选） */
        private List<String> judgeFields = new ArrayList<>();
        /** 可选判定字段 [{value,label}] */
        private List<Map<String, String>> judgeFieldOptions = new ArrayList<>();
        private Boolean simpleDefaultCallback;
        private Boolean requireVisitBeforeClose;
        /** 正式单可走智能体回访的紧急程度编码（多选） */
        private List<String> formalUrgencyCodes = new ArrayList<>();
        /** 可选紧急程度 [{value,label,color}] */
        private List<Map<String, String>> formalUrgencyOptions = new ArrayList<>();
        /** 字典 water_visit_sample_condition，供页面快捷芯片 */
        private List<String> sampleConditions = new ArrayList<>();
        /** 来电业务受理默认工单模板 */
        private Long intakeTemplateId;
        /** 简易纠偏自动办结窗口（天） */
        private Integer simpleReconcileDays;
    }

    @Data
    public static class PolicySaveRequest {
        @NotNull
        private Boolean aiEnabled;
        private Long aiAgentId;
        /** null = 不改条件池；有值则按合并规则覆盖 */
        private List<ConditionItem> conditions;
        /** 兼容旧字段 REPORT | RESOLVED */
        private String triggerStage;
        /** 二级触发分流节点，如：上报 */
        private String triggerStatus;
        /** @deprecated 兼容旧单字段 */
        private String judgeField;
        /** 分流判定主依据字段（可多选） */
        private List<String> judgeFields;
        private Boolean simpleDefaultCallback;
        private Boolean requireVisitBeforeClose;
        /** 正式单可走智能体回访的紧急程度编码（多选） */
        private List<String> formalUrgencyCodes;
        /** 来电业务受理默认工单模板 */
        private Long intakeTemplateId;
        /** 简易纠偏自动办结窗口（天） */
        private Integer simpleReconcileDays;
    }

    @Data
    public static class DecisionView {
        /** AI | MANUAL */
        private String channel;
        private String reason;
    }
}
