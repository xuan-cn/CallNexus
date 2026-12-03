package org.dromara.customer.ticket.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.customer.ticket.service.TicketSampleService;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@RestController
@RequestMapping("/api/v1/ticket-samples")
@SaCheckPermission("callcenter:ticket-sample:manage")
@RequiredArgsConstructor
public class TicketSampleController {
    private final TicketSampleService service;

    @GetMapping
    public R<TicketSampleService.Page> page(@RequestParam(required = false) Long templateId,
        @RequestParam(required = false) String sourceKey, @RequestParam(required = false) String status,
        @RequestParam(defaultValue = "1") int pageNum, @RequestParam(defaultValue = "20") int pageSize) {
        return R.ok(service.page(templateId, sourceKey, status, pageNum, pageSize));
    }

    @GetMapping("/departments")
    public R<List<TicketSampleService.Department>> departments() {
        return R.ok(service.departments());
    }

    @PostMapping("/preview")
    public R<TicketSampleService.ImportResult> preview(@RequestPart MultipartFile file, @RequestParam Long templateId,
        @RequestParam String categoryField, @RequestParam String topicField) {
        return R.ok(service.preview(file, templateId, categoryField, topicField));
    }

    @PostMapping("/import")
    public R<TicketSampleService.ImportResult> upload(@RequestPart MultipartFile file, @RequestParam Long templateId,
        @RequestParam String categoryField, @RequestParam String topicField) {
        return R.ok(service.upload(file, templateId, categoryField, topicField));
    }

    @PutMapping("/{id}")
    public R<Void> update(@PathVariable Long id, @RequestBody TicketSampleService.Change change) {
        service.update(id, change);
        return R.ok();
    }

    @PostMapping("/batch-review")
    public R<TicketSampleService.BatchResult> reviewBatch(@RequestBody TicketSampleService.BatchReview request) {
        return R.ok(service.reviewBatch(request));
    }

    @GetMapping("/batch-review/scope")
    public R<TicketSampleService.BatchPreview> previewBatchScope(@RequestParam(required = false) Long templateId,
        @RequestParam(required = false) String sourceKey, @RequestParam(required = false) String status, @RequestParam String action) {
        return R.ok(service.previewBatchScope(templateId, sourceKey, status, action));
    }

    @PostMapping("/batch-review/scope")
    public R<TicketSampleService.BatchSlice> reviewBatchScope(@RequestBody TicketSampleService.ScopedBatchReview request) {
        return R.ok(service.reviewBatchScope(request));
    }
}
