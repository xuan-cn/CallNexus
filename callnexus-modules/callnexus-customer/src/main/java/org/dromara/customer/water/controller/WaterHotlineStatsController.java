package org.dromara.customer.water.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.customer.water.service.WaterHotlineStatsService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.time.LocalDate;
import java.util.Map;

/** 供水热线报表 / 大屏 */
@SaCheckLogin
@RestController
@RequestMapping("/api/v1/water/hotline-stats")
@RequiredArgsConstructor
public class WaterHotlineStatsController {
    private final WaterHotlineStatsService waterHotlineStatsService;

    @GetMapping("/dashboard")
    public R<Map<String, Object>> dashboard(
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day
    ) {
        return R.ok(waterHotlineStatsService.dashboard(day));
    }

    @GetMapping("/reports/{reportId}")
    public R<Map<String, Object>> report(
        @PathVariable String reportId,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate beginDate,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate
    ) {
        return R.ok(waterHotlineStatsService.report(reportId, beginDate, endDate));
    }

    @GetMapping("/reports/{reportId}/export")
    public void export(
        @PathVariable String reportId,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate beginDate,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
        HttpServletResponse response
    ) throws IOException {
        waterHotlineStatsService.exportReport(reportId, beginDate, endDate, response);
    }
}
