package org.dromara.call.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import cn.dev33.satoken.stp.StpUtil;
import lombok.RequiredArgsConstructor;
import org.dromara.call.domain.request.CallRecordPageQuery;
import org.dromara.call.domain.response.CallRecordResponse;
import org.dromara.call.service.CallRecordApplicationService;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

@RestController
@RequestMapping("/api/v1/call-records")
@RequiredArgsConstructor
public class CallRecordController {
    private final CallRecordApplicationService applicationService;

    /**
     * 通话记录菜单要 list；工单处理页只按 ticketId / businessCallId 查本单通话，
     * 办理角色通常没有通话记录菜单权限。
     */
    @GetMapping
    @SaCheckPermission(value = {"callcenter:call-record:list", "callcenter:ticket:create"}, mode = SaMode.OR)
    public TableDataInfo<CallRecordResponse> page(CallRecordPageQuery query, PageQuery pageQuery) {
        if (!StpUtil.hasPermission("callcenter:call-record:list")) {
            boolean scoped = query != null && (query.getTicketId() != null
                || StringUtils.hasText(query.getBusinessCallId()));
            if (!scoped) {
                throw new ServiceException("无权查询全部通话记录");
            }
        }
        return applicationService.page(query, pageQuery);
    }

    @GetMapping("/{id}")
    @SaCheckPermission(value = {"callcenter:call-record:query", "callcenter:ticket:create"}, mode = SaMode.OR)
    public R<CallRecordResponse> get(@PathVariable Long id) {
        return R.ok(applicationService.get(id));
    }

    @GetMapping("/{id}/recording/download")
    @SaCheckPermission(value = {"callcenter:call-record:query", "callcenter:ticket:create"}, mode = SaMode.OR)
    public void downloadRecording(@PathVariable Long id, HttpServletResponse response) throws IOException {
        applicationService.downloadRecording(id, response);
    }
}
