package org.dromara.customer.water.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaIgnore;
import cn.dev33.satoken.annotation.SaMode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.customer.water.domain.dto.WaterDtos;
import org.dromara.customer.water.service.WaterDispatchStatusSyncService;
import org.dromara.customer.water.service.WaterIntegrationService;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@SaCheckLogin
@RestController
@RequestMapping("/api/v1/water")
@RequiredArgsConstructor
public class WaterIntegrationController {
    private final WaterIntegrationService waterIntegrationService;
    private final WaterDispatchStatusSyncService waterDispatchStatusSyncService;

    /** 坐席只读运行模式，不含密钥 */
    @GetMapping("/runtime")
    public R<java.util.Map<String, Object>> runtime() {
        WaterDtos.ConfigView config = waterIntegrationService.getConfig();
        return R.ok(java.util.Map.of(
            "mode", config.getMode() == null ? "REAL" : config.getMode(),
            "updatedAt", config.getUpdatedAt() == null ? "" : config.getUpdatedAt()
        ));
    }

    @GetMapping("/config")
    @SaCheckPermission(value = {"callcenter:water:view", "callcenter:water:config:query"}, mode = SaMode.OR)
    public R<WaterDtos.ConfigView> getConfig() {
        return R.ok(waterIntegrationService.getConfig());
    }

    @PutMapping("/config")
    @SaCheckPermission("callcenter:water:config:edit")
    public R<WaterDtos.ConfigView> saveConfig(@Valid @RequestBody WaterDtos.ConfigSaveRequest request) {
        return R.ok(waterIntegrationService.saveConfig(request));
    }

    @PostMapping("/config/reset")
    @SaCheckPermission("callcenter:water:config:edit")
    public R<WaterDtos.ConfigView> resetConfig() {
        return R.ok(waterIntegrationService.resetConfig());
    }

    @PostMapping("/probe")
    @SaCheckPermission("callcenter:water:probe")
    public R<WaterDtos.ProbeResult> probe(@RequestParam(required = false) String apiKey,
                                          @RequestBody(required = false) WaterDtos.ProbeRequest body) {
        String key = body != null && body.getApiKey() != null && !body.getApiKey().isBlank()
            ? body.getApiKey() : apiKey;
        if (key == null || key.isBlank()) {
            return R.fail("缺少 apiKey");
        }
        java.util.Map<String, Object> params = body == null || body.getParams() == null
            ? java.util.Map.of() : body.getParams();
        return R.ok(waterIntegrationService.probe(key, params));
    }

    @GetMapping("/account-by-phone")
    public R<WaterDtos.AccountByPhoneResult> accountByPhone(@RequestParam String phone,
                                                            @RequestParam(required = false) String sourceCallId,
                                                            @RequestParam(required = false) String district) {
        return R.ok(waterIntegrationService.accountByPhone(phone, context(sourceCallId, phone, district)));
    }

    @GetMapping("/account-profile")
    public R<WaterDtos.AccountProfile> accountProfile(@RequestParam String accountNo,
                                                      @RequestParam(required = false) String sourceCallId,
                                                      @RequestParam(required = false) String phone,
                                                      @RequestParam(required = false) String district) {
        return R.ok(waterIntegrationService.accountProfile(accountNo, context(sourceCallId, phone, district)));
    }

    @GetMapping("/billing")
    public R<WaterDtos.BillingResult> billing(@RequestParam String accountNo,
                                              @RequestParam(required = false, defaultValue = "CALLCENTER") String channel,
                                              @RequestParam(required = false) String sourceCallId,
                                              @RequestParam(required = false) String phone,
                                              @RequestParam(required = false) String district) {
        return R.ok(waterIntegrationService.billing(accountNo, channel, context(sourceCallId, phone, district)));
    }

    @GetMapping("/outage")
    public R<WaterDtos.OutageResult> outage(@RequestParam String accountNo,
                                            @RequestParam(required = false) String sourceCallId,
                                            @RequestParam(required = false) String phone,
                                            @RequestParam(required = false) String district) {
        return R.ok(waterIntegrationService.outage(accountNo, context(sourceCallId, phone, district)));
    }

    @GetMapping("/departments")
    public R<List<WaterDtos.DepartmentNode>> departments() {
        return R.ok(waterIntegrationService.departments());
    }

    /** 传业务参数，客户回推荐转办部门（坐席确认即可） */
    @PostMapping("/departments/suggest")
    public R<WaterDtos.DepartmentSuggestResult> suggestDepartment(@RequestBody(required = false) WaterDtos.DepartmentSuggestRequest request) {
        return R.ok(waterIntegrationService.suggestDepartment(request));
    }

    /** 坐席弹屏：转人工交接卡（AI小结、来源、强制人工识别） */
    @GetMapping("/calls/{businessCallId}/handoff")
    public R<WaterDtos.CallHandoffContext> handoff(@PathVariable String businessCallId,
                                                   @RequestParam(required = false) String phone) {
        return R.ok(waterIntegrationService.resolveHandoff(businessCallId, phone));
    }

    @PostMapping("/tickets/push")
    public R<WaterDtos.TicketPushResult> push(@Valid @RequestBody WaterDtos.TicketPushRequest request) {
        if (request.getSuggestedDeptCode() == null || request.getSuggestedDeptCode().isBlank()) {
            cn.dev33.satoken.stp.StpUtil.checkPermission("callcenter:ticket:create");
        }
        return R.ok(waterIntegrationService.pushTicket(request));
    }

    /** 正式工单未推送 / 推送失败后按工单号补推二级 */
    @PostMapping("/tickets/repush")
    public R<WaterDtos.TicketPushResult> repush(@RequestParam String ticketNo) {
        return R.ok(waterIntegrationService.repushTicket(ticketNo));
    }

    /** 催办 / 重发 / 终止 / 跟进（新诉求）同步客户二级系统 */
    @PostMapping("/tickets/secondary-op")
    public R<WaterDtos.TicketSecondaryOpResult> secondaryOp(@Valid @RequestBody WaterDtos.TicketSecondaryOpRequest request) {
        return R.ok(waterIntegrationService.pushSecondaryOp(request));
    }

    @GetMapping("/tickets/status")
    public R<WaterDtos.DispatchStatusView> status(@RequestParam String ticketNo,
                                                  @RequestParam(required = false) String externalTicketNo) {
        return R.ok(waterIntegrationService.queryStatus(ticketNo, externalTicketNo));
    }

    @GetMapping("/tickets/dispatch")
    public R<WaterDtos.DispatchStatusView> dispatch(@RequestParam String ticketNo,
                                                    @RequestParam(required = false) String externalTicketNo) {
        return R.ok(waterIntegrationService.getDispatch(ticketNo, externalTicketNo));
    }

    @PostMapping("/tickets/mock-advance")
    public R<WaterDtos.DispatchStatusView> mockAdvance(@RequestParam String ticketNo) {
        return R.ok(waterIntegrationService.mockAdvance(ticketNo));
    }

    /** 主动拉取未办结二级单进度（补偿回调缺失） */
    @PostMapping("/tickets/dispatch/sync")
    @SaCheckPermission(value = {"callcenter:water:dispatch", "callcenter:water:query", "callcenter:water:view"}, mode = SaMode.OR)
    public R<Integer> syncDispatchStatus() {
        return R.ok(waterDispatchStatusSyncService.syncOpenDispatches());
    }

    /** 客户系统回调入口：免登录，按租户 + 回调密钥校验 */
    @SaIgnore
    @PostMapping("/callback/tickets")
    public R<WaterDtos.DispatchStatusView> callback(@RequestBody WaterDtos.DispatchStatusView payload,
                                                    HttpServletRequest request) {
        String tenantId = resolveCallbackTenant(request);
        String secret = firstHeader(request, "X-Callback-Secret", "X-Water-Callback-Secret");
        return R.ok(waterIntegrationService.applyCallback(tenantId, secret, payload));
    }

    /**
     * 热线风格状态回写（字段对齐对方 SynOrderState，URL 使用我方地址）。
     * POST JSON: { "responseID","responseState","responseUpdateTime" }
     * 返回: { "code":"0","msg":"成功" }
     */
    @SaIgnore
    @PostMapping({"/callback/home/SynOrderState", "/home/SynOrderState"})
    public WaterDtos.HotlineSynOrderStateResponse synOrderState(
        @RequestBody WaterDtos.HotlineSynOrderStateRequest body,
        HttpServletRequest request) {
        try {
            String tenantId = resolveCallbackTenant(request);
            String secret = firstHeader(request, "X-Callback-Secret", "X-Water-Callback-Secret");
            if (secret == null || secret.isBlank()) {
                secret = request.getParameter("callbackSecret");
            }
            waterIntegrationService.applyHotlineSynOrderState(tenantId, secret, body);
            return WaterDtos.HotlineSynOrderStateResponse.ok();
        } catch (Exception ex) {
            return WaterDtos.HotlineSynOrderStateResponse.fail(ex.getMessage());
        }
    }

    private String resolveCallbackTenant(HttpServletRequest request) {
        String tenantId = firstHeader(request, "X-Tenant-Id", "tenant-id");
        if (tenantId == null || tenantId.isBlank()) {
            tenantId = request.getParameter("tenantId");
        }
        if (tenantId == null || tenantId.isBlank()) {
            tenantId = "000000";
        }
        return tenantId.trim();
    }

    private WaterDtos.QueryContext context(String sourceCallId, String phone, String district) {
        WaterDtos.QueryContext ctx = new WaterDtos.QueryContext();
        ctx.setSourceCallId(sourceCallId);
        ctx.setPhone(phone);
        ctx.setDistrict(district);
        return ctx;
    }

    private String firstHeader(HttpServletRequest request, String... names) {
        for (String name : names) {
            String value = request.getHeader(name);
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return null;
    }
}
