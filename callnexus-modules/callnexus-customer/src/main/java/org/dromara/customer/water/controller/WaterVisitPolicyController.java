package org.dromara.customer.water.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.customer.water.domain.dto.WaterVisitPolicyDtos;
import org.dromara.customer.water.service.WaterVisitPolicyService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@SaCheckLogin
@RestController
@RequestMapping("/api/v1/water/visit-policy")
@RequiredArgsConstructor
public class WaterVisitPolicyController {
    private final WaterVisitPolicyService visitPolicyService;

    @GetMapping
    @SaCheckPermission(value = {
        "callcenter:water:biz-config",
        "callcenter:water:visit-conditions",
        "callcenter:water:view",
        "callcenter:ticket:create"
    }, mode = SaMode.OR)
    public R<WaterVisitPolicyDtos.PolicyView> get() {
        return R.ok(visitPolicyService.getPolicy());
    }

    @PutMapping
    @SaCheckPermission(value = {"callcenter:water:biz-config", "callcenter:water:config:edit"}, mode = SaMode.OR)
    public R<WaterVisitPolicyDtos.PolicyView> save(@Valid @RequestBody WaterVisitPolicyDtos.PolicySaveRequest request) {
        return R.ok(visitPolicyService.savePolicy(request));
    }

    /** 分流条件页：保存共用条件池（带添加人；总开关在回访分流页） */
    @PutMapping("/conditions")
    @SaCheckPermission(value = {
        "callcenter:water:visit-conditions",
        "callcenter:water:biz-config",
        "callcenter:water:config:edit",
        "callcenter:water:view",
        "callcenter:ticket:create"
    }, mode = SaMode.OR)
    public R<WaterVisitPolicyDtos.PolicyView> saveConditions(
        @Valid @RequestBody WaterVisitPolicyDtos.ConditionsSaveRequest request) {
        return R.ok(visitPolicyService.saveConditions(request));
    }
}
