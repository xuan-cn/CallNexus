package org.dromara.customer.water.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.customer.water.domain.WaterOpinionAlert;
import org.dromara.customer.water.domain.WaterOpinionRule;
import org.dromara.customer.water.domain.dto.WaterOpinionDtos;
import org.dromara.customer.water.service.WaterOpinionAlertService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** 舆情分析前置预警 */
@SaCheckLogin
@RestController
@RequestMapping("/api/v1/water/opinion-alerts")
@RequiredArgsConstructor
public class WaterOpinionAlertController {
    private final WaterOpinionAlertService waterOpinionAlertService;

    @SaCheckPermission(value = {"callcenter:water-opinion:view", "callcenter:water-hotline:topic"}, mode = SaMode.OR)
    @GetMapping("/overview")
    public R<Map<String, Object>> overview() {
        return R.ok(waterOpinionAlertService.overview());
    }

    @SaCheckPermission(value = {"callcenter:water-opinion:view", "callcenter:water-hotline:topic"}, mode = SaMode.OR)
    @GetMapping("/briefing")
    public R<Map<String, Object>> briefing(
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day
    ) {
        return R.ok(waterOpinionAlertService.briefing(day));
    }

    @SaCheckPermission(value = {"callcenter:water-opinion:view", "callcenter:water-hotline:topic"}, mode = SaMode.OR)
    @GetMapping("/rules")
    public R<List<WaterOpinionRule>> rules() {
        return R.ok(waterOpinionAlertService.rules());
    }

    @SaCheckPermission("callcenter:water-opinion:config")
    @PostMapping("/rules")
    public R<WaterOpinionRule> saveRule(@RequestBody WaterOpinionDtos.RuleSaveRequest request) {
        return R.ok(waterOpinionAlertService.saveRule(request));
    }

    @SaCheckPermission(value = {"callcenter:water-opinion:view", "callcenter:water-hotline:topic"}, mode = SaMode.OR)
    @GetMapping
    public TableDataInfo<WaterOpinionAlert> alerts(WaterOpinionDtos.AlertQuery query, PageQuery pageQuery) {
        return waterOpinionAlertService.alerts(query, pageQuery);
    }

    @SaCheckPermission(value = {"callcenter:water-opinion:scan", "callcenter:water-opinion:view"}, mode = SaMode.OR)
    @PostMapping("/scan")
    public R<Map<String, Object>> scan() {
        return R.ok(waterOpinionAlertService.scan());
    }

    @SaCheckPermission("callcenter:water-opinion:handle")
    @PostMapping("/{id}/handle")
    public R<WaterOpinionAlert> handle(@PathVariable Long id, @RequestBody WaterOpinionDtos.HandleRequest request) {
        return R.ok(waterOpinionAlertService.handle(id, request));
    }
}
