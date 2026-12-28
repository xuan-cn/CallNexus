package org.dromara.customer.water.service;

import lombok.RequiredArgsConstructor;
import org.dromara.ai.service.WaterOutageQueryService;
import org.dromara.ai.service.model.WaterOutageQueryResult;
import org.dromara.customer.water.domain.dto.WaterDtos;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * 停水查询适配：customer 对接结果转为 AI 播报 DTO。
 */
@Service
@RequiredArgsConstructor
public class WaterOutageQueryServiceImpl implements WaterOutageQueryService {
    private final WaterIntegrationService waterIntegrationService;

    @Override
    public WaterOutageQueryResult queryOutage(String accountNo) {
        String no = trim(accountNo);
        if (!StringUtils.hasText(no)) {
            return new WaterOutageQueryResult(false, null, false, null, null, null, null, null, null,
                "请提供户号后再查询停水信息。", "缺少户号", List.of());
        }
        try {
            WaterDtos.OutageResult outage = waterIntegrationService.outage(no, null);
            boolean has = Boolean.TRUE.equals(outage.getHasOutage());
            String type = blankTo(outage.getOutageType(), "停水");
            String summary;
            if (has) {
                StringBuilder sb = new StringBuilder();
                sb.append("户号").append(blankTo(outage.getAccountNo(), no))
                    .append("当前有").append(type).append("。");
                if (StringUtils.hasText(outage.getReason())) {
                    sb.append("事由：").append(outage.getReason().trim()).append("。");
                }
                if (StringUtils.hasText(outage.getStartTime())) {
                    sb.append("开始时间").append(outage.getStartTime()).append("。");
                }
                if (StringUtils.hasText(outage.getExpectedRestoreTime())) {
                    if (restorePassed(outage.getExpectedRestoreTime())) {
                        sb.append("预计恢复时间").append(outage.getExpectedRestoreTime()).append("已过，尚未确认复水。");
                    } else {
                        sb.append("预计恢复").append(outage.getExpectedRestoreTime()).append("。");
                    }
                }
                if (StringUtils.hasText(outage.getImpactScope())) {
                    sb.append("影响范围").append(outage.getImpactScope().trim()).append("。");
                }
                if (StringUtils.hasText(outage.getEmergencyWaterPoints())) {
                    sb.append("应急供水点").append(outage.getEmergencyWaterPoints().trim()).append("。");
                }
                summary = sb.toString();
            } else if (Boolean.TRUE.equals(outage.getUpcoming())) {
                StringBuilder sb = new StringBuilder();
                sb.append("户号").append(blankTo(outage.getAccountNo(), no))
                    .append("当前尚未停水");
                if (StringUtils.hasText(outage.getStartTime())) {
                    sb.append("，将于").append(outage.getStartTime()).append("开始");
                }
                sb.append("。");
                if (StringUtils.hasText(outage.getReason())) {
                    sb.append("事由：").append(outage.getReason().trim()).append("。");
                }
                if (StringUtils.hasText(outage.getExpectedRestoreTime())) {
                    sb.append("预计恢复").append(outage.getExpectedRestoreTime()).append("。");
                }
                if (StringUtils.hasText(outage.getImpactScope())) {
                    sb.append("影响范围").append(outage.getImpactScope().trim()).append("。");
                }
                summary = sb.toString();
            } else if (Boolean.TRUE.equals(outage.getRestored()) && StringUtils.hasText(outage.getRestoreAnnounceBody())) {
                summary = outage.getRestoreAnnounceBody().trim();
            } else {
                summary = "户号" + blankTo(outage.getAccountNo(), no) + "当前未查到生效中的停水信息。";
            }
            List<String> tips = outage.getWarmTips() == null ? List.of() : new ArrayList<>(outage.getWarmTips());
            return new WaterOutageQueryResult(
                true,
                blankTo(outage.getAccountNo(), no),
                has,
                outage.getOutageType(),
                outage.getReason(),
                outage.getStartTime(),
                outage.getExpectedRestoreTime(),
                outage.getImpactScope(),
                outage.getEmergencyWaterPoints(),
                summary,
                has ? "HAS_OUTAGE" : (Boolean.TRUE.equals(outage.getUpcoming()) ? "UPCOMING"
                    : (Boolean.TRUE.equals(outage.getRestored()) ? "RESTORED" : "NO_OUTAGE")),
                tips,
                Boolean.TRUE.equals(outage.getRestored())
            );
        } catch (Exception e) {
            return new WaterOutageQueryResult(false, no, false, null, null, null, null, null, null,
                "暂时查不到停水信息，请稍后再试或转人工。", e.getMessage(), List.of());
        }
    }

    private static boolean restorePassed(String expectedRestoreTime) {
        try {
            return java.time.LocalDateTime.parse(expectedRestoreTime.trim(),
                java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
                .isBefore(java.time.LocalDateTime.now());
        } catch (Exception ignored) {
            return false;
        }
    }

    private static String trim(String value) {
        return value == null ? null : value.trim();
    }

    private static String blankTo(String value, String fallback) {
        return StringUtils.hasText(value) ? value.trim() : fallback;
    }
}
