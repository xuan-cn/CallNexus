package org.dromara.customer.water.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.dromara.ai.workflow.AiWorkflowBusinessService.Result;
import org.dromara.common.core.domain.R;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.customer.water.domain.dto.WaterOutageDtos;
import org.dromara.customer.water.service.WaterOutageAccountFillService;
import org.dromara.customer.water.service.WaterOutageLocationBusinessService;
import org.dromara.customer.water.service.WaterOutageService;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

@SaCheckLogin
@RestController
@RequestMapping("/api/v1/water/outage-notices")
@RequiredArgsConstructor
public class WaterOutageController {

    private final WaterOutageService waterOutageService;
    private final WaterOutageLocationBusinessService locationLookup;
    private final WaterOutageAccountFillService fillService;

    @PostMapping("/accounts/fill")
    @SaCheckPermission(value = {"callcenter:water-outage:add", "callcenter:water-outage:edit",
        "callcenter:water:view", "callcenter:water:biz-config", "callcenter:water:config:edit"}, mode = SaMode.OR)
    public R<WaterOutageAccountFillService.FillResult> fillAccounts(@RequestBody WaterOutageAccountFillService.FillRequest request) {
        return R.ok(fillService.fill(request));
    }

    @GetMapping("/public-by-location")
    @SaCheckPermission(value = {"callcenter:water-outage:query", "callcenter:water:view", "callcenter:water:biz-config"}, mode = SaMode.OR)
    public R<Result> publicByLocation(@RequestParam String location) {
        return R.ok(locationLookup.query(Map.of("location", location)));
    }

    @GetMapping
    @SaCheckPermission(value = {"callcenter:water-outage:query", "callcenter:water:view", "callcenter:water:biz-config"}, mode = SaMode.OR)
    public TableDataInfo<WaterOutageDtos.NoticeView> page(WaterOutageDtos.Query query, PageQuery pageQuery) {
        return waterOutageService.page(query, pageQuery);
    }

    @GetMapping("/map-url")
    @SaCheckPermission(value = {"callcenter:water-outage:query", "callcenter:water-outage:add", "callcenter:water-outage:edit",
        "callcenter:water:view", "callcenter:water:biz-config"}, mode = SaMode.OR)
    public R<WaterOutageDtos.MapUrlView> mapUrl() {
        return R.ok(waterOutageService.mapUrl());
    }

    @GetMapping("/import-template")
    @SaCheckPermission(value = {"callcenter:water-outage:import", "callcenter:water-outage:add", "callcenter:water-outage:edit",
        "callcenter:water:view", "callcenter:water:biz-config"}, mode = SaMode.OR)
    public void importTemplate(HttpServletResponse response) {
        waterOutageService.downloadImportTemplate(response);
    }

    @PostMapping("/import-preview")
    @SaCheckPermission(value = {"callcenter:water-outage:import", "callcenter:water-outage:add", "callcenter:water-outage:edit",
        "callcenter:water:view", "callcenter:water:biz-config"}, mode = SaMode.OR)
    public R<WaterOutageDtos.ImportResult> importPreview(@RequestPart MultipartFile file) {
        return R.ok(waterOutageService.parseImport(file));
    }

    @GetMapping("/{id}")
    @SaCheckPermission(value = {"callcenter:water-outage:query", "callcenter:water:view", "callcenter:water:biz-config"}, mode = SaMode.OR)
    public R<WaterOutageDtos.NoticeView> get(@PathVariable Long id) {
        return R.ok(waterOutageService.get(id));
    }

    @PostMapping
    @SaCheckPermission(value = {"callcenter:water-outage:add", "callcenter:water:view", "callcenter:water:biz-config", "callcenter:water:config:edit"}, mode = SaMode.OR)
    public R<WaterOutageDtos.NoticeView> create(@Valid @RequestBody WaterOutageDtos.SaveRequest request) {
        return R.ok(waterOutageService.create(request));
    }

    @PutMapping("/{id}")
    @SaCheckPermission(value = {"callcenter:water-outage:edit", "callcenter:water:view", "callcenter:water:biz-config", "callcenter:water:config:edit"}, mode = SaMode.OR)
    public R<WaterOutageDtos.NoticeView> update(@PathVariable Long id, @Valid @RequestBody WaterOutageDtos.SaveRequest request) {
        return R.ok(waterOutageService.update(id, request));
    }

    @DeleteMapping("/{id}")
    @SaCheckPermission(value = {"callcenter:water-outage:remove", "callcenter:water:view", "callcenter:water:biz-config", "callcenter:water:config:edit"}, mode = SaMode.OR)
    public R<Void> remove(@PathVariable Long id) {
        waterOutageService.remove(id);
        return R.ok();
    }

    @PostMapping("/{id}/activate")
    @SaCheckPermission(value = {"callcenter:water-outage:edit", "callcenter:water:view", "callcenter:water:biz-config", "callcenter:water:config:edit"}, mode = SaMode.OR)
    public R<WaterOutageDtos.NoticeView> activate(@PathVariable Long id) {
        return R.ok(waterOutageService.activate(id));
    }

    @PostMapping("/{id}/restore")
    @SaCheckPermission(value = {"callcenter:water-outage:edit", "callcenter:water:view", "callcenter:water:biz-config", "callcenter:water:config:edit"}, mode = SaMode.OR)
    public R<WaterOutageDtos.NoticeView> restore(@PathVariable Long id,
                                                 @RequestBody(required = false) WaterOutageDtos.RestoreRequest request) {
        return R.ok(waterOutageService.restore(id, "MANUAL", request));
    }

    @PostMapping("/{id}/postpone")
    @SaCheckPermission(value = {"callcenter:water-outage:edit", "callcenter:water:view", "callcenter:water:biz-config", "callcenter:water:config:edit"}, mode = SaMode.OR)
    public R<WaterOutageDtos.NoticeView> postpone(@PathVariable Long id, @RequestBody WaterOutageDtos.PostponeRequest request) {
        return R.ok(waterOutageService.postpone(id, request));
    }

    @PostMapping("/{id}/re-outage")
    @SaCheckPermission(value = {"callcenter:water-outage:edit", "callcenter:water:view", "callcenter:water:biz-config", "callcenter:water:config:edit"}, mode = SaMode.OR)
    public R<WaterOutageDtos.NoticeView> reOutage(@PathVariable Long id, @RequestBody WaterOutageDtos.ReoutageRequest request) {
        return R.ok(waterOutageService.reOutage(id, request));
    }

    @PostMapping("/{id}/archive")
    @SaCheckPermission(value = {"callcenter:water-outage:edit", "callcenter:water:view", "callcenter:water:biz-config", "callcenter:water:config:edit"}, mode = SaMode.OR)
    public R<WaterOutageDtos.NoticeView> archive(@PathVariable Long id) {
        return R.ok(waterOutageService.archive(id));
    }

    @PostMapping("/{id}/void")
    @SaCheckPermission(value = {"callcenter:water-outage:edit", "callcenter:water:view", "callcenter:water:biz-config", "callcenter:water:config:edit"}, mode = SaMode.OR)
    public R<WaterOutageDtos.NoticeView> voidNotice(@PathVariable Long id) {
        return R.ok(waterOutageService.voidNotice(id));
    }

    @PostMapping("/{id}/accounts/import")
    @SaCheckPermission(value = {"callcenter:water-outage:import", "callcenter:water-outage:edit", "callcenter:water:view", "callcenter:water:biz-config"}, mode = SaMode.OR)
    public R<WaterOutageDtos.NoticeView> importAccounts(@PathVariable Long id, @RequestPart MultipartFile file) {
        return R.ok(waterOutageService.importAccounts(id, file));
    }

    @PostMapping("/{id}/publish")
    @SaCheckPermission(value = {"callcenter:water-outage:edit", "callcenter:water:view", "callcenter:water:biz-config", "callcenter:water:config:edit"}, mode = SaMode.OR)
    public R<WaterOutageDtos.NoticeView> publish(@PathVariable Long id) {
        return R.ok(waterOutageService.publish(id));
    }

    @PostMapping("/{id}/unpublish")
    @SaCheckPermission(value = {"callcenter:water-outage:edit", "callcenter:water:view", "callcenter:water:biz-config", "callcenter:water:config:edit"}, mode = SaMode.OR)
    public R<WaterOutageDtos.NoticeView> unpublish(@PathVariable Long id) {
        return R.ok(waterOutageService.unpublish(id));
    }

    @PostMapping("/{id}/map-callback")
    @SaCheckPermission(value = {"callcenter:water-outage:edit", "callcenter:water-outage:add", "callcenter:water:view", "callcenter:water:biz-config"}, mode = SaMode.OR)
    public R<WaterOutageDtos.NoticeView> mapCallback(@PathVariable Long id, @RequestBody WaterOutageDtos.MapCallbackRequest request) {
        return R.ok(waterOutageService.applyMapCallback(id, request));
    }
}
