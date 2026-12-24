package org.dromara.customer.water.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.customer.water.domain.dto.WaterArrearsOutageDtos;
import org.dromara.customer.water.service.WaterArrearsOutageService;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@SaCheckLogin
@RestController
@RequestMapping("/api/v1/water/arrears-outages")
@RequiredArgsConstructor
public class WaterArrearsOutageController {

    private final WaterArrearsOutageService waterArrearsOutageService;

    @GetMapping
    @SaCheckPermission(value = {"callcenter:water-arrears-outage:query", "callcenter:water-outage:query",
        "callcenter:water:view", "callcenter:water:biz-config"}, mode = SaMode.OR)
    public TableDataInfo<WaterArrearsOutageDtos.View> page(WaterArrearsOutageDtos.Query query, PageQuery pageQuery) {
        return waterArrearsOutageService.page(query, pageQuery);
    }

    @GetMapping("/{id}")
    @SaCheckPermission(value = {"callcenter:water-arrears-outage:query", "callcenter:water-outage:query",
        "callcenter:water:view", "callcenter:water:biz-config"}, mode = SaMode.OR)
    public R<WaterArrearsOutageDtos.View> get(@PathVariable Long id) {
        return R.ok(waterArrearsOutageService.get(id));
    }

    @PostMapping
    @SaCheckPermission(value = {"callcenter:water-arrears-outage:add", "callcenter:water-outage:add",
        "callcenter:water:view", "callcenter:water:biz-config"}, mode = SaMode.OR)
    public R<WaterArrearsOutageDtos.View> create(@Valid @RequestBody WaterArrearsOutageDtos.SaveRequest request) {
        return R.ok(waterArrearsOutageService.create(request));
    }

    @PutMapping("/{id}")
    @SaCheckPermission(value = {"callcenter:water-arrears-outage:edit", "callcenter:water-outage:edit",
        "callcenter:water:view", "callcenter:water:biz-config"}, mode = SaMode.OR)
    public R<WaterArrearsOutageDtos.View> update(@PathVariable Long id,
                                                 @Valid @RequestBody WaterArrearsOutageDtos.SaveRequest request) {
        return R.ok(waterArrearsOutageService.update(id, request));
    }

    @DeleteMapping("/{id}")
    @SaCheckPermission(value = {"callcenter:water-arrears-outage:remove", "callcenter:water-outage:remove",
        "callcenter:water:view", "callcenter:water:biz-config"}, mode = SaMode.OR)
    public R<Void> remove(@PathVariable Long id) {
        waterArrearsOutageService.remove(id);
        return R.ok();
    }

    @PostMapping("/batch-remove")
    @SaCheckPermission(value = {"callcenter:water-arrears-outage:remove", "callcenter:water-outage:remove",
        "callcenter:water:view", "callcenter:water:biz-config"}, mode = SaMode.OR)
    public R<Void> removeBatch(@RequestBody List<Long> ids) {
        waterArrearsOutageService.removeBatch(ids);
        return R.ok();
    }

    @PostMapping("/batch-restore")
    @SaCheckPermission(value = {"callcenter:water-arrears-outage:edit", "callcenter:water-outage:edit",
        "callcenter:water:view", "callcenter:water:biz-config"}, mode = SaMode.OR)
    public R<Integer> restoreBatch(@RequestBody List<Long> ids) {
        return R.ok(waterArrearsOutageService.restoreBatch(ids));
    }

    @PostMapping("/{id}/restore")
    @SaCheckPermission(value = {"callcenter:water-arrears-outage:edit", "callcenter:water-outage:edit",
        "callcenter:water:view", "callcenter:water:biz-config"}, mode = SaMode.OR)
    public R<WaterArrearsOutageDtos.View> restore(@PathVariable Long id) {
        return R.ok(waterArrearsOutageService.restore(id));
    }

    @PostMapping("/{id}/void")
    @SaCheckPermission(value = {"callcenter:water-arrears-outage:edit", "callcenter:water-outage:edit",
        "callcenter:water:view", "callcenter:water:biz-config"}, mode = SaMode.OR)
    public R<WaterArrearsOutageDtos.View> voidRow(@PathVariable Long id) {
        return R.ok(waterArrearsOutageService.voidRow(id));
    }

    @GetMapping("/import-template")
    @SaCheckPermission(value = {"callcenter:water-arrears-outage:import", "callcenter:water-arrears-outage:add",
        "callcenter:water-outage:import", "callcenter:water:view"}, mode = SaMode.OR)
    public void importTemplate(HttpServletResponse response) {
        waterArrearsOutageService.downloadImportTemplate(response);
    }

    @PostMapping("/import-preview")
    @SaCheckPermission(value = {"callcenter:water-arrears-outage:import", "callcenter:water-arrears-outage:add",
        "callcenter:water-outage:import", "callcenter:water:view"}, mode = SaMode.OR)
    public R<WaterArrearsOutageDtos.ImportResult> importPreview(@RequestPart MultipartFile file) {
        return R.ok(waterArrearsOutageService.parseImport(file));
    }

    @PostMapping("/import-commit")
    @SaCheckPermission(value = {"callcenter:water-arrears-outage:import", "callcenter:water-arrears-outage:add",
        "callcenter:water-outage:import", "callcenter:water:view"}, mode = SaMode.OR)
    public R<Integer> importCommit(@RequestBody WaterArrearsOutageDtos.ImportCommitRequest request) {
        return R.ok(waterArrearsOutageService.commitImport(request));
    }
}
