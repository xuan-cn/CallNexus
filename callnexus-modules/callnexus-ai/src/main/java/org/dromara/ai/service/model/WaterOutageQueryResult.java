package org.dromara.ai.service.model;

import java.util.List;

/** 停水信息查询结果。 */
public record WaterOutageQueryResult(
    boolean ok,
    String accountNo,
    boolean hasOutage,
    String outageType,
    String reason,
    String startTime,
    String expectedRestoreTime,
    String impactScope,
    String emergencyWaterPoints,
    String speakableSummary,
    String message,
    List<String> warmTips,
    boolean restored
) {
    public WaterOutageQueryResult(
        boolean ok,
        String accountNo,
        boolean hasOutage,
        String outageType,
        String reason,
        String startTime,
        String expectedRestoreTime,
        String impactScope,
        String emergencyWaterPoints,
        String speakableSummary,
        String message,
        List<String> warmTips
    ) {
        this(ok, accountNo, hasOutage, outageType, reason, startTime, expectedRestoreTime,
            impactScope, emergencyWaterPoints, speakableSummary, message, warmTips, false);
    }
}
