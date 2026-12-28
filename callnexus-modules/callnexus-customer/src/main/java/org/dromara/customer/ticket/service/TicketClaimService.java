package org.dromara.customer.ticket.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.customer.ticket.domain.Ticket;
import org.dromara.customer.ticket.mapper.TicketMapper;
import org.dromara.customer.ticket.support.InternalTicketDeptSupport;
import org.dromara.customer.ticket.support.TicketHandlePaths;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.Date;
import java.util.List;

/** Ticket claim lock for process-page write mutual exclusion. ASCII-only source. */
@Service
@RequiredArgsConstructor
public class TicketClaimService {

    private final TicketMapper ticketMapper;
    private final JdbcTemplate jdbcTemplate;
    private final InternalTicketDeptSupport deptSupport;

    @Transactional(rollbackFor = Exception.class)
    public Ticket claim(Long ticketId) {
        Ticket ticket = requireTicket(ticketId);
        assertCanClaimInternal(ticket);
        Long userId = LoginHelper.getUserId();
        if (userId == null) {
            throw new ServiceException("\u8bf7\u5148\u767b\u5f55\u540e\u518d\u5904\u7406\u5de5\u5355");
        }
        if (ticket.getClaimUserId() != null && ticket.getClaimUserId().equals(userId)) {
            return ticket;
        }
        // Internal: if current holder is outside assign dept, handling-dept user may take over
        if (ticket.getClaimUserId() != null
            && TicketHandlePaths.isInternal(ticket.getHandlePath())
            && matchesAssignDepartment(ticket)
            && !claimHolderInAssignDepartment(ticket)) {
            return forceClaim(ticket, userId);
        }
        // Page-enter claim: occupied by someone else is a view-only result, not a failure.
        if (ticket.getClaimUserId() != null && !ticket.getClaimUserId().equals(userId)) {
            return ticket;
        }
        return forceClaim(ticket, userId);
    }

    public void assertWritable(Long ticketId) {
        assertWritable(requireTicket(ticketId));
    }

    public void assertWritable(Ticket ticket) {
        if (ticket == null) {
            throw new ServiceException("\u5de5\u5355\u4e0d\u5b58\u5728");
        }
        Long userId = LoginHelper.getUserId();
        if (userId == null) {
            throw new ServiceException("\u8bf7\u5148\u767b\u5f55\u540e\u518d\u64cd\u4f5c\u5de5\u5355");
        }
        assertCanClaimInternal(ticket);
        if (ticket.getClaimUserId() == null) {
            claim(ticket.getId());
            return;
        }
        if (ticket.getClaimUserId().equals(userId)) {
            return;
        }
        // Same-dept takeover when holder is not in assign dept (wrong auto-claim)
        if (TicketHandlePaths.isInternal(ticket.getHandlePath())
            && matchesAssignDepartment(ticket)
            && !claimHolderInAssignDepartment(ticket)) {
            forceClaim(ticket, userId);
            return;
        }
        String who = StringUtils.hasText(ticket.getClaimUserName())
            ? ticket.getClaimUserName()
            : "\u5176\u4ed6\u5750\u5e2d";
        throw new ServiceException(
            "\u5de5\u5355\u5df2\u88ab\u300c" + who + "\u300d\u8ba4\u9886\u5904\u7406\uff0c\u60a8\u5f53\u524d\u4e3a\u53ea\u8bfb");
    }

    /** Agent-dept close/urge may proceed even if the handling department still holds the claim. */
    public void assertInternalAgentWritable(Ticket ticket) {
        if (ticket == null) {
            throw new ServiceException("\u5de5\u5355\u4e0d\u5b58\u5728");
        }
        if (LoginHelper.getUserId() == null) {
            throw new ServiceException("\u8bf7\u5148\u767b\u5f55\u540e\u518d\u64cd\u4f5c\u5de5\u5355");
        }
        if (!TicketHandlePaths.isInternal(ticket.getHandlePath())) {
            assertWritable(ticket);
            return;
        }
        if (LoginHelper.isSuperAdmin() || deptSupport.matchesCreateDepartment(ticket)) {
            return;
        }
        throw new ServiceException("\u4ec5\u5750\u5e2d\u90e8\u95e8\u53ef\u529e\u7ed3\u6216\u50ac\u529e\u5185\u90e8\u5de5\u5355");
    }

    public boolean isClaimedByMe(Ticket ticket) {
        if (ticket == null || ticket.getClaimUserId() == null) {
            return false;
        }
        Long userId = LoginHelper.getUserId();
        return userId != null && userId.equals(ticket.getClaimUserId());
    }

    private Ticket forceClaim(Ticket ticket, Long userId) {
        String name = currentDisplayName();
        Date now = new Date();
        ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
            .eq(Ticket::getId, ticket.getId())
            .set(Ticket::getClaimUserId, userId)
            .set(Ticket::getClaimUserName, name)
            .set(Ticket::getClaimAt, now));
        return requireTicket(ticket.getId());
    }

    /** Internal tickets: assign-dept staff handle nodes; create-dept staff close. */
    private void assertCanClaimInternal(Ticket ticket) {
        if (!TicketHandlePaths.isInternal(ticket.getHandlePath())) {
            return;
        }
        if (LoginHelper.isSuperAdmin()) {
            return;
        }
        if (deptSupport.matchesCreateDepartment(ticket) || matchesAssignDepartment(ticket)) {
            return;
        }
        throw new ServiceException("\u4ec5\u5750\u5e2d\u90e8\u95e8\u6216\u8f6c\u529e\u90e8\u95e8\u53ef\u8ba4\u9886/\u529e\u7406\u5185\u90e8\u5de5\u5355");
    }

    private boolean claimHolderInAssignDepartment(Ticket ticket) {
        Long holderId = ticket.getClaimUserId();
        if (holderId == null) {
            return false;
        }
        String assignCode = blank(ticket.getAssignDeptCode());
        String assignName = normalizeDeptName(ticket.getAssignDeptName());
        Long holderDeptId = loadUserDeptId(holderId);
        if (deptIdMatches(assignCode, holderDeptId)) {
            return true;
        }
        return deptNameMatches(assignName, loadDeptName(holderDeptId));
    }

    private boolean matchesAssignDepartment(Ticket ticket) {
        String assignCode = blank(ticket.getAssignDeptCode());
        String assignName = normalizeDeptName(ticket.getAssignDeptName());
        if (!StringUtils.hasText(assignCode) && !StringUtils.hasText(assignName)) {
            return false;
        }
        Long sessionDeptId = null;
        String sessionDeptName = null;
        Long userId = null;
        try {
            var user = LoginHelper.getLoginUser();
            if (user != null) {
                sessionDeptId = user.getDeptId();
                sessionDeptName = user.getDeptName();
                userId = user.getUserId();
            }
        } catch (Exception ignored) {
            // fall through
        }
        if (userId == null) {
            userId = LoginHelper.getUserId();
        }
        if (deptIdMatches(assignCode, sessionDeptId) || deptNameMatches(assignName, sessionDeptName)) {
            return true;
        }
        if (deptIdMatches(assignCode, LoginHelper.getDeptId())
            || deptNameMatches(assignName, LoginHelper.getDeptName())) {
            return true;
        }
        Long dbDeptId = loadUserDeptId(userId);
        if (deptIdMatches(assignCode, dbDeptId)) {
            return true;
        }
        return deptNameMatches(assignName, loadDeptName(dbDeptId));
    }

    private boolean deptIdMatches(String assignCode, Long deptId) {
        return StringUtils.hasText(assignCode) && deptId != null
            && assignCode.equals(String.valueOf(deptId));
    }

    private boolean deptNameMatches(String assignName, String deptName) {
        String left = normalizeDeptName(assignName);
        String right = normalizeDeptName(deptName);
        return StringUtils.hasText(left) && left.equals(right);
    }

    private String normalizeDeptName(String name) {
        if (name == null) {
            return "";
        }
        return name.trim().replaceAll("[/\\\\]+\\s*$", "").trim();
    }

    private Long loadUserDeptId(Long userId) {
        if (userId == null) {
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

    private String loadDeptName(Long deptId) {
        if (deptId == null) {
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

    private Ticket requireTicket(Long ticketId) {
        if (ticketId == null) {
            throw new ServiceException("\u5de5\u5355\u4e0d\u5b58\u5728");
        }
        Ticket ticket = ticketMapper.selectById(ticketId);
        if (ticket == null) {
            throw new ServiceException("\u5de5\u5355\u4e0d\u5b58\u5728");
        }
        return ticket;
    }

    private static String blank(String value) {
        return value == null ? "" : value.trim();
    }

    private static String currentDisplayName() {
        try {
            var user = LoginHelper.getLoginUser();
            if (user != null && StringUtils.hasText(user.getNickname())) {
                return user.getNickname().trim();
            }
        } catch (Exception ignored) {
            // fall through
        }
        String username = LoginHelper.getUsername();
        return StringUtils.hasText(username) ? username : "\u5750\u5e2d";
    }
}
