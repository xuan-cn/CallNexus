package org.dromara.customer.water.domain.dto;

import lombok.Data;

import java.math.BigDecimal;

public final class WaterOpinionDtos {
    private WaterOpinionDtos() {
    }

    @Data
    public static class RuleSaveRequest {
        private Long id;
        private String ruleName;
        private String metricCode;
        private String windowType;
        private String groupBy;
        private BigDecimal watchThreshold;
        private BigDecimal warnThreshold;
        private BigDecimal urgentThreshold;
        private BigDecimal riseRate;
        private BigDecimal minBaseline;
        private Boolean enabled;
        private String remark;
    }

    @Data
    public static class AlertQuery {
        private String status;
        private String alertLevel;
        private String metricCode;
        private String keyword;
    }

    @Data
    public static class HandleRequest {
        private String status;
        private String transferredTo;
        private String remark;
    }
}
