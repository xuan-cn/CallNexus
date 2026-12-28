package org.dromara.customer.ticket.support;

import lombok.RequiredArgsConstructor;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.customer.ticket.domain.Ticket;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * Internal ticket department gates:
 * create/close/urge belong to the creating agent department;
 * sign through report belong to the assigned handling department.
 */
@Component
@RequiredArgsConstructor
public class InternalTicketDeptSupport {

    private final JdbcTemplate jdbcTemplate;

    public boolean isInternalOperableTicket(Ticket ticket) {
        return ticket != null
            && TicketHandlePaths.isInternal(ticket.getHandlePath())
            && !TicketHandlePaths.isPipeNetworkDept(ticket.getAssignDeptName());
    }

    public boolean matchesAssignDepartment(Ticket ticket) {
        if (ticket == null) {
            return false;
        }
        String assignCode = blank(ticket.getAssignDeptCode());
        String assignName = normalizeDeptName(ticket.getAssignDeptName());
        if (!StringUtils.hasText(assignCode) && !StringUtils.hasText(assignName)) {
            return false;
        }
        Long loginDeptId = resolveLoginDeptId();
        if (deptIdMatches(assignCode, loginDeptId)) {
            return true;
        }
        return deptNameMatches(assignName, loadDeptName(loginDeptId))
            || deptNameMatches(assignName, loginDeptName());
    }

    public boolean matchesCreateDepartment(Ticket ticket) {
        if (ticket == null) {
            return false;
        }
        Long userId = LoginHelper.getUserId();
        if (userId != null && ticket.getCreateBy() != null && userId.equals(ticket.getCreateBy())) {
            return true;
        }
        Long createDeptId = resolveCreateDeptId(ticket);
        Long loginDeptId = resolveLoginDeptId();
        return createDeptId != null && loginDeptId != null && createDeptId.equals(loginDeptId);
    }

    public Long resolveCreateDeptId(Ticket ticket) {
        if (ticket == null) {
            return null;
        }
        Long creatorDeptId = loadUserDeptId(ticket.getCreateBy());
        if (creatorDeptId != null) {
            return creatorDeptId;
        }
        return ticket.getCreateDept();
    }

    public Long resolveLoginDeptId() {
        Long userId = LoginHelper.getUserId();
        Long dbDeptId = loadUserDeptId(userId);
        if (dbDeptId != null) {
            return dbDeptId;
        }
        try {
            var user = LoginHelper.getLoginUser();
            if (user != null && user.getDeptId() != null) {
                return user.getDeptId();
            }
        } catch (Exception ignored) {
            // fall through
        }
        return LoginHelper.getDeptId();
    }

    public Long loadUserDeptId(Long userId) {
        if (userId == null || jdbcTemplate == null) {
            return null;
        }
        try {
            List<Long> rows = jdbcTemplate.query(
                "SELECT dept_id FROM sys_user WHERE user_id = ? AND del_flag = '0' LIMIT 1",
                (rs, i) -> rs.getObject(1) == null ? null : rs.getLong(1),
                userId);
            return rows.isEmpty() ? null : rows.get(0);
        } catch (Exception ignored) {
            return null;
        }
    }

    private String loginDeptName() {
        try {
            var user = LoginHelper.getLoginUser();
            if (user != null && StringUtils.hasText(user.getDeptName())) {
                return user.getDeptName();
            }
        } catch (Exception ignored) {
            // fall through
        }
        return LoginHelper.getDeptName();
    }

    private String loadDeptName(Long deptId) {
        if (deptId == null || jdbcTemplate == null) {
            return null;
        }
        try {
            List<String> rows = jdbcTemplate.query(
                "SELECT dept_name FROM sys_dept WHERE dept_id = ? AND del_flag = '0' LIMIT 1",
                (rs, i) -> rs.getString(1),
                deptId);
            return rows.isEmpty() ? null : rows.get(0);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static boolean deptIdMatches(String assignCode, Long deptId) {
        return StringUtils.hasText(assignCode) && deptId != null
            && assignCode.equals(String.valueOf(deptId));
    }

    private static boolean deptNameMatches(String left, String right) {
        String a = normalizeDeptName(left);
        String b = normalizeDeptName(right);
        return StringUtils.hasText(a) && a.equals(b);
    }

    private static String normalizeDeptName(String name) {
        if (name == null) {
            return "";
        }
        return name.trim().replaceAll("[/\\\\]+\\s*$", "").trim();
    }

    private static String blank(String value) {
        return value == null ? "" : value.trim();
    }
}
