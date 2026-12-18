package org.dromara.customer.ticket.listener;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.common.sse.dto.SseMessageDto;
import org.dromara.common.sse.utils.SseMessageUtils;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.customer.ticket.event.TicketInternalNoticeEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** SSE notice for internal ticket dept assign / handler dispatch. ASCII-only source. */
@Slf4j
@Component
@RequiredArgsConstructor
public class TicketInternalNoticeListener {

    private final JdbcTemplate jdbcTemplate;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onInternalNotice(TicketInternalNoticeEvent event) {
        if (event == null || event.ticketId() == null || !StringUtils.hasText(event.noticeType())) {
            return;
        }
        try {
            List<Long> userIds = resolveTargets(event);
            if (userIds.isEmpty()) {
                log.debug("internal notice skipped, no targets, type={}, ticketId={}",
                    event.noticeType(), event.ticketId());
                return;
            }
            String ticketNo = StringUtils.hasText(event.ticketNo())
                ? event.ticketNo().trim() : String.valueOf(event.ticketId());
            String type;
            String message;
            String eventId;
            if (TicketInternalNoticeEvent.ASSIGN_HANDLER.equals(event.noticeType())) {
                type = "TICKET_INTERNAL_ASSIGN_HANDLER";
                eventId = "ticket-internal-handler:" + event.ticketId() + ":"
                    + (event.handlerUserId() == null ? "0" : event.handlerUserId());
                String who = StringUtils.hasText(event.handlerUserName())
                    ? event.handlerUserName().trim() : "";
                message = "\u5185\u90e8\u5de5\u5355 " + ticketNo + " \u5df2\u6d3e\u5de5"
                    + (who.isEmpty() ? "" : "\u7ed9\u60a8")
                    + "\uff0c\u8bf7\u53ca\u65f6\u529e\u7406";
            } else {
                type = "TICKET_INTERNAL_ASSIGN_DEPT";
                eventId = "ticket-internal-dept:" + event.ticketId();
                String dept = StringUtils.hasText(event.assignDeptName())
                    ? event.assignDeptName().trim() : "";
                message = "\u5185\u90e8\u5de5\u5355 " + ticketNo
                    + (dept.isEmpty() ? "" : " \u5df2\u4ea4\u529e\u300c" + dept + "\u300d")
                    + "\uff0c\u8bf7\u7b7e\u6536\u529e\u7406";
            }

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("type", type);
            payload.put("eventId", eventId);
            payload.put("ticketId", event.ticketId().toString());
            payload.put("ticketNo", ticketNo);
            payload.put("assignDeptCode", blank(event.assignDeptCode()));
            payload.put("assignDeptName", blank(event.assignDeptName()));
            payload.put("handlerUserId", event.handlerUserId() == null ? "" : event.handlerUserId().toString());
            payload.put("handlerUserName", blank(event.handlerUserName()));
            payload.put("message", message);

            SseMessageDto dto = new SseMessageDto();
            dto.setUserIds(userIds);
            dto.setMessage(JsonUtils.toJsonString(payload));
            SseMessageUtils.publishMessage(dto);
        } catch (Exception exception) {
            log.warn("send internal ticket notice failed, type={}, ticketId={}",
                event.noticeType(), event.ticketId(), exception);
        }
    }

    private List<Long> resolveTargets(TicketInternalNoticeEvent event) {
        Set<Long> ids = new LinkedHashSet<>();
        if (TicketInternalNoticeEvent.ASSIGN_HANDLER.equals(event.noticeType())) {
            if (event.handlerUserId() != null) {
                ids.add(event.handlerUserId());
            }
        } else if (TicketInternalNoticeEvent.ASSIGN_DEPT.equals(event.noticeType())) {
            ids.addAll(findDeptUserIds(event.assignDeptCode(), event.assignDeptName()));
        }
        if (event.operatorUserId() != null) {
            ids.remove(event.operatorUserId());
        }
        return new ArrayList<>(ids);
    }

    private List<Long> findDeptUserIds(String deptCode, String deptName) {
        String tenantId = TenantHelper.getTenantId();
        if (!StringUtils.hasText(tenantId)) {
            return List.of();
        }
        Long deptId = resolveDeptId(tenantId, deptCode, deptName);
        if (deptId == null) {
            return List.of();
        }
        try {
            return jdbcTemplate.query(
                """
                    SELECT user_id FROM sys_user
                    WHERE tenant_id = ? AND dept_id = ? AND del_flag = '0' AND status = '0'
                    """,
                (rs, row) -> rs.getLong(1),
                tenantId, deptId);
        } catch (Exception ex) {
            log.warn("query dept users failed, deptId={}", deptId, ex);
            return List.of();
        }
    }

    private Long resolveDeptId(String tenantId, String deptCode, String deptName) {
        if (StringUtils.hasText(deptCode)) {
            String code = deptCode.trim();
            try {
                return Long.parseLong(code);
            } catch (NumberFormatException ignored) {
                // fall through: treat as dept_name / custom code
            }
            try {
                List<Long> byName = jdbcTemplate.query(
                    """
                        SELECT dept_id FROM sys_dept
                        WHERE tenant_id = ? AND del_flag = '0'
                          AND (dept_name = ? OR dept_category = ?)
                        LIMIT 1
                        """,
                    (rs, row) -> rs.getLong(1),
                    tenantId, code, code);
                if (!byName.isEmpty()) {
                    return byName.get(0);
                }
            } catch (Exception ignored) {
                // continue
            }
        }
        if (StringUtils.hasText(deptName)) {
            try {
                List<Long> byName = jdbcTemplate.query(
                    """
                        SELECT dept_id FROM sys_dept
                        WHERE tenant_id = ? AND del_flag = '0' AND dept_name = ?
                        LIMIT 1
                        """,
                    (rs, row) -> rs.getLong(1),
                    tenantId, deptName.trim());
                if (!byName.isEmpty()) {
                    return byName.get(0);
                }
            } catch (Exception ignored) {
                // ignore
            }
        }
        return null;
    }

    private static String blank(String value) {
        return value == null ? "" : value.trim();
    }
}
