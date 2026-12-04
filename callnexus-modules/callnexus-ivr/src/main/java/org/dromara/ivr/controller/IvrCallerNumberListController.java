package org.dromara.ivr.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.ivr.service.IvrCallerNumberListService;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/ivr-caller-number-lists")
@RequiredArgsConstructor
public class IvrCallerNumberListController {
    private final IvrCallerNumberListService service;

    @GetMapping("/options")
    @SaCheckPermission("callcenter:ivr-flow:list")
    public R<List<IvrCallerNumberListService.View>> options() {
        return R.ok(service.lists(false));
    }

    @GetMapping
    @SaCheckPermission("callcenter:ivr-flow:update")
    public R<List<IvrCallerNumberListService.View>> lists() {
        return R.ok(service.lists(true));
    }

    @PostMapping
    @SaCheckPermission("callcenter:ivr-flow:update")
    public R<Long> create(@Valid @RequestBody IvrCallerNumberListService.Input request) {
        return R.ok(service.save(null, request));
    }

    @PutMapping("/{id}")
    @SaCheckPermission("callcenter:ivr-flow:update")
    public R<Long> update(@PathVariable Long id, @Valid @RequestBody IvrCallerNumberListService.Input request) {
        return R.ok(service.save(id, request));
    }
}
