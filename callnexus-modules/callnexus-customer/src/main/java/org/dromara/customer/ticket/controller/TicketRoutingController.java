package org.dromara.customer.ticket.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.customer.ticket.service.TicketRoutingService;
import org.dromara.customer.ticket.service.TicketSampleIndexService;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@SaCheckLogin
@RestController
@RequestMapping("/api/v1/ticket-routing")
@RequiredArgsConstructor
public class TicketRoutingController {
    private final TicketRoutingService service;
    private final TicketSampleIndexService sampleIndex;

    @GetMapping("/departments")
    @SaCheckPermission("callcenter:ticket-routing:manage")
    public R<List<TicketRoutingService.Department>> departments() {
        return R.ok(service.departments());
    }

    @GetMapping("/system-departments")
    @SaCheckPermission("callcenter:ticket-routing:manage")
    public R<List<TicketRoutingService.SystemDepartment>> systemDepartments() {
        return R.ok(service.systemDepartments());
    }

    @PutMapping("/departments")
    @SaCheckPermission("callcenter:ticket-routing:manage")
    public R<Void> saveDepartment(@RequestBody TicketRoutingService.Department request) {
        service.saveDepartment(request);
        return R.ok();
    }

    @GetMapping("/policies")
    @SaCheckPermission("callcenter:ticket-routing:manage")
    public R<List<TicketRoutingService.Policy>> policies() {
        return R.ok(service.policies());
    }

    @PutMapping("/policies/{templateId}")
    @SaCheckPermission("callcenter:ticket-routing:manage")
    public R<Void> savePolicy(@PathVariable Long templateId, @RequestBody TicketRoutingService.Policy request) {
        service.savePolicy(templateId, request);
        return R.ok();
    }

    @GetMapping("/sample-index/{templateId}")
    @SaCheckPermission("callcenter:ticket-routing:manage")
    public R<TicketSampleIndexService.IndexStatus> sampleIndex(@PathVariable Long templateId) {
        return R.ok(sampleIndex.status(templateId));
    }

    @PutMapping("/sample-index/{templateId}")
    @SaCheckPermission("callcenter:ticket-routing:manage")
    public R<Void> configureSampleIndex(@PathVariable Long templateId, @RequestBody IndexConfig request) {
        sampleIndex.configure(templateId, request.enabled(), request.dataReviewed());
        return R.ok();
    }

    @PutMapping("/sample-index/{templateId}/classification")
    @SaCheckPermission("callcenter:ticket-routing:manage")
    public R<Void> configureClassification(@PathVariable Long templateId, @RequestBody ClassificationConfig request) {
        sampleIndex.configureClassification(templateId, request.enabled(), request.categoryField(), request.topicField(), request.dataReviewed());
        return R.ok();
    }

    @PostMapping("/trial")
    @SaCheckPermission("callcenter:ticket-routing:manage")
    public R<TicketRoutingService.TrialResult> trial(@RequestBody TicketRoutingService.TrialRequest request) {
        return R.ok(service.trial(request));
    }

    /** 坐席建单预览：与工单「改部门」同一套样本推荐 */
    @PostMapping("/preview")
    @SaCheckPermission("callcenter:ticket:create")
    public R<TicketRoutingService.PreviewResult> preview(@RequestBody TicketRoutingService.PreviewRequest request) {
        return R.ok(service.preview(request));
    }

    @GetMapping("/tickets/{id}")
    public R<TicketRoutingService.ResultView> result(@PathVariable Long id) {
        return R.ok(service.result(id));
    }

    @PostMapping("/tickets/{id}/refresh")
    @SaCheckPermission("callcenter:ticket:create")
    public R<TicketRoutingService.ResultView> refresh(@PathVariable Long id) {
        return R.ok(service.refresh(id));
    }

    @PostMapping("/tickets/{id}/sample-test")
    @SaCheckPermission(value = {"callcenter:ticket:create", "callcenter:ticket-sample:manage"}, mode = SaMode.AND)
    public R<String> testSample(@PathVariable Long id, @RequestBody Confirmation request) {
        return R.ok("测试样本已处理", service.testSample(id, request.departmentCode()));
    }

    @PutMapping("/tickets/{id}/confirmation")
    @SaCheckPermission("callcenter:ticket:create")
    public R<Void> confirm(@PathVariable Long id, @RequestBody Confirmation request) {
        service.confirm(id, request.departmentCode());
        return R.ok();
    }

    public record Confirmation(String departmentCode) { }
    public record IndexConfig(boolean enabled, boolean dataReviewed) { }
    public record ClassificationConfig(boolean enabled, String categoryField, String topicField, boolean dataReviewed) { }
}
