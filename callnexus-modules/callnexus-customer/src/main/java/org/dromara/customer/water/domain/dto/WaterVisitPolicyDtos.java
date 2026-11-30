package org.dromara.customer.water.domain.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

public final class WaterVisitPolicyDtos {
    private WaterVisitPolicyDtos() {
    }

    @Data
    public static class ConditionItem {
        private String id;
        private String text;
    }

    @Data
    public static class PolicyView {
        private Boolean aiEnabled;
        private List<ConditionItem> conditions = new ArrayList<>();
        /** REPORT | RESOLVED */
        private String triggerStage;
        private Boolean simpleDefaultCallback;
        private Boolean requireVisitBeforeClose;
        /** 字典 water_visit_sample_condition，供页面快捷芯片 */
        private List<String> sampleConditions = new ArrayList<>();
    }

    @Data
    public static class PolicySaveRequest {
        @NotNull
        private Boolean aiEnabled;
        private List<ConditionItem> conditions = new ArrayList<>();
        /** REPORT | RESOLVED */
        private String triggerStage;
        private Boolean simpleDefaultCallback;
        private Boolean requireVisitBeforeClose;
    }

    @Data
    public static class DecisionView {
        /** AI | MANUAL */
        private String channel;
        private String reason;
    }
}
