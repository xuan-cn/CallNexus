package org.dromara.customer.ticket.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.customer.ticket.domain.request.CreateTicketRequest;
import org.dromara.customer.ticket.domain.request.TicketCloseRequest;
import org.dromara.customer.ticket.domain.request.TicketInternalNodeRequest;
import org.dromara.customer.ticket.domain.request.TicketPageQuery;
import org.dromara.customer.ticket.domain.request.TicketProcessActionRequest;
import org.dromara.customer.ticket.domain.request.UpdateTicketDeadlineRequest;
import org.dromara.customer.ticket.domain.request.UpdateTicketUrgencyRequest;
import org.dromara.customer.ticket.domain.response.TicketProcessEventResponse;
import org.dromara.customer.ticket.domain.response.TicketResponse;
import org.dromara.customer.ticket.service.TicketApplicationService;
import org.dromara.customer.ticket.service.TicketPdfExportService;
import org.dromara.customer.ticket.service.TicketProcessService;
import org.dromara.customer.form.service.BusinessDataExportService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.PutMapping;

import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.Map;

@SaCheckLogin
@RestController
@RequestMapping("/api/v1/tickets")
@RequiredArgsConstructor
public class TicketController {
    private static final int MAX_EXPORT_ROWS = 5000;
    private final TicketApplicationService applicationService;
    private final TicketProcessService processService;
    private final BusinessDataExportService exportService;
    private final TicketPdfExportService ticketPdfExportService;

    @GetMapping
    public TableDataInfo<TicketResponse> page(TicketPageQuery query, PageQuery pageQuery) {
        return applicationService.page(query, pageQuery);
    }

    @PostMapping("/search")
    public TableDataInfo<TicketResponse> search(@RequestBody TicketPageQuery query) {
        return applicationService.page(query, new PageQuery(normalizePageSize(query.getPageSize()), normalizePageNum(query.getPageNum())));
    }

    @PostMapping("/export")
    public void export(@RequestBody TicketPageQuery query, jakarta.servlet.http.HttpServletResponse response) {
        TableDataInfo<TicketResponse> data = applicationService.page(query, new PageQuery(MAX_EXPORT_ROWS, 1));
        if (data.getTotal() > MAX_EXPORT_ROWS) {
            throw new org.dromara.common.core.exception.ServiceException("单次最多导出 " + MAX_EXPORT_ROWS + " 条工单，请缩小查询范围");
        }
        exportService.exportTickets(data.getRows(), query.getTemplateId(), response);
    }

    @GetMapping("/{id}")
    public R<TicketResponse> get(@PathVariable Long id) {
        return R.ok(applicationService.get(id));
    }

    /** 进处理页自动认领：无人则占用；已占用则返回当前认领信息 */
    @PostMapping("/{id}/claim")
    public R<TicketResponse> claim(@PathVariable Long id) {
        return R.ok(applicationService.claim(id));
    }

    /** 工单详情 PDF 导出（预留：版式对齐客户分区，字段有值则输出） */
    @GetMapping("/{id}/export-pdf")
    public void exportPdf(@PathVariable Long id, HttpServletResponse response) {
        ticketPdfExportService.exportPdf(id, response);
    }

    @PostMapping
    @SaCheckPermission("callcenter:ticket:create")
    public R<Long> create(@Valid @RequestBody CreateTicketRequest request) {
        return R.ok(applicationService.create(request));
    }

    @PostMapping("/{id}/submit")
    public R<Void> submit(@PathVariable Long id) {
        applicationService.submit(id);
        return R.ok();
    }

    @PostMapping("/{id}/resolve")
    @SaCheckPermission("callcenter:ticket:create")
    public R<Void> resolveDirectly(@PathVariable Long id,
                                   @RequestBody(required = false) TicketCloseRequest request) {
        applicationService.resolveDirectly(id, request);
        return R.ok();
    }

    @PostMapping("/{id}/close")
    public R<Void> close(@PathVariable Long id) {
        applicationService.close(id);
        return R.ok();
    }

    @PutMapping("/{id}/deadline")
    @SaCheckPermission("callcenter:ticket:create")
    public R<Void> updateDeadline(@PathVariable Long id, @Valid @RequestBody UpdateTicketDeadlineRequest request) {
        applicationService.updateDeadline(id, request);
        return R.ok();
    }

    @PutMapping("/{id}/urgency")
    @SaCheckPermission("callcenter:ticket:update-urgency")
    public R<Void> updateUrgency(@PathVariable Long id, @Valid @RequestBody UpdateTicketUrgencyRequest request) {
        applicationService.updateUrgency(id, request);
        return R.ok();
    }

    @GetMapping("/{id}/events")
    public R<List<TicketProcessEventResponse>> events(@PathVariable Long id) {
        return R.ok(processService.listEvents(id));
    }

    @PostMapping("/{id}/process")
    @SaCheckPermission("callcenter:ticket:create")
    public R<TicketResponse> process(@PathVariable Long id, @Valid @RequestBody TicketProcessActionRequest request) {
        return R.ok(processService.applyAction(id, request));
    }

    /** 内部工单节点：接单/审批通过/驳回/开始处理/办结 */
    @PostMapping("/{id}/internal-node")
    @SaCheckPermission("callcenter:ticket:create")
    public R<TicketResponse> advanceInternalNode(@PathVariable Long id,
                                                 @Valid @RequestBody TicketInternalNodeRequest request) {
        return R.ok(processService.advanceInternalNode(id, request));
    }

    @PostMapping("/{id}/extract-opinion")
    @SaCheckPermission("callcenter:ticket:create")
    public R<TicketResponse> extractOpinion(@PathVariable Long id, @RequestBody(required = false) Map<String, String> body) {
        String sourceText = body == null ? null : body.get("sourceText");
        return R.ok(processService.extractOpinion(id, sourceText));
    }

    private int normalizePageNum(Integer pageNum) {
        return pageNum == null || pageNum < 1 ? 1 : pageNum;
    }

    private int normalizePageSize(Integer pageSize) {
        return pageSize == null || pageSize < 1 ? 10 : Math.min(pageSize, 200);
    }
}
