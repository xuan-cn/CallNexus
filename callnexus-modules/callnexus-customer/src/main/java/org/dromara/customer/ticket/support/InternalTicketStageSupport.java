package org.dromara.customer.ticket.support;

import lombok.RequiredArgsConstructor;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.customer.ticket.domain.Ticket;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Date;
import java.util.List;

/**
 * Internal ticket stage helpers: operator phone, 姓名（手机）, photo checks, dispatch stamp.
 */
@Component
@RequiredArgsConstructor
public class InternalTicketStageSupport {

    private final JdbcTemplate jdbcTemplate;

    public String operatorName() {
        try {
            var user = LoginHelper.getLoginUser();
            if (user != null && StringUtils.hasText(user.getNickname())) {
                return user.getNickname().trim();
            }
            String username = LoginHelper.getUsername();
            if (StringUtils.hasText(username)) {
                return username.trim();
            }
        } catch (Exception ignored) {
            // no login context
        }
        return "系统";
    }

    public String operatorPhone() {
        try {
            return phoneOf(LoginHelper.getUserId());
        } catch (Exception ignored) {
            return "";
        }
    }

    public String phoneOf(Long userId) {
        if (userId == null || jdbcTemplate == null) {
            return "";
        }
        try {
            List<String> rows = jdbcTemplate.query(
                "SELECT phonenumber FROM sys_user WHERE user_id = ? LIMIT 1",
                (rs, i) -> rs.getString(1),
                userId);
            if (rows.isEmpty() || !StringUtils.hasText(rows.get(0))) {
                return "";
            }
            return rows.get(0).trim();
        } catch (Exception ignored) {
            return "";
        }
    }

    public void stampDispatch(Ticket ticket) {
        if (ticket == null) {
            return;
        }
        ticket.setDispatchPerson(operatorName());
        ticket.setDispatchPhone(operatorPhone());
        ticket.setDispatchAt(new Date());
    }

    /**
     * 旧单可能只有派单时间，没有派单人和各环节电话。按建单人和已记录姓名补齐。
     * @return 是否改过工单字段
     */
    public boolean fillMissingStagePeople(Ticket ticket) {
        if (ticket == null) {
            return false;
        }
        boolean changed = false;
        if (!StringUtils.hasText(ticket.getDispatchPerson()) && ticket.getCreateBy() != null) {
            UserBrief creator = userOf(ticket.getCreateBy());
            if (creator != null) {
                ticket.setDispatchPerson(creator.name());
                if (!StringUtils.hasText(ticket.getDispatchPhone())) {
                    ticket.setDispatchPhone(creator.phone());
                }
                changed = true;
            }
        }
        changed |= fillPhone(ticket.getDispatchPerson(), ticket.getDispatchPhone(), ticket::setDispatchPhone);
        changed |= fillPhone(ticket.getSignPerson(), ticket.getSignPhone(), ticket::setSignPhone);
        changed |= fillPhone(ticket.getArrivePerson(), ticket.getArrivePhone(), ticket::setArrivePhone);
        changed |= fillPhone(ticket.getProcessPerson(), ticket.getProcessPhone(), ticket::setProcessPhone);
        changed |= fillPhone(ticket.getCompletePerson(), ticket.getCompletePhone(), ticket::setCompletePhone);
        changed |= fillPhone(ticket.getReporterName(), ticket.getReportPhone(), ticket::setReportPhone);
        changed |= fillPhone(ticket.getCloserName(), ticket.getCloserPhone(), ticket::setCloserPhone);
        if (!StringUtils.hasText(ticket.getArrivalOnTime())) {
            String arrivalOnTime = inferArrivalOnTime(ticket);
            if (StringUtils.hasText(arrivalOnTime)) {
                ticket.setArrivalOnTime(arrivalOnTime);
                changed = true;
            }
        }
        return changed;
    }

    public String inferArrivalOnTime(Ticket ticket) {
        if (ticket == null) {
            return "";
        }
        if (Boolean.TRUE.equals(ticket.getSkipArrival())) {
            return "无需进场";
        }
        Date expected = ticket.getExpectedArrivalAt();
        if (expected == null && ticket.getAssignTime() != null) {
            expected = Date.from(ticket.getAssignTime().toInstant().plusSeconds(3600));
        }
        if (ticket.getArrivalAt() == null) {
            return expected != null && new Date().after(expected) ? "未及时" : "";
        }
        if (expected == null) {
            return "未及时";
        }
        return ticket.getArrivalAt().after(expected) ? "未及时" : "及时";
    }

    public String phoneOfName(String name) {
        if (!StringUtils.hasText(name) || jdbcTemplate == null) {
            return "";
        }
        String key = name.trim();
        try {
            List<String> rows = jdbcTemplate.query(
                """
                SELECT phonenumber FROM sys_user
                WHERE del_flag = '0' AND (nick_name = ? OR user_name = ?)
                LIMIT 1
                """,
                (rs, i) -> rs.getString(1),
                key, key);
            if (rows.isEmpty() || !StringUtils.hasText(rows.get(0))) {
                return "";
            }
            return rows.get(0).trim();
        } catch (Exception ignored) {
            return "";
        }
    }

    private boolean fillPhone(String name, String phone, java.util.function.Consumer<String> setter) {
        if (!StringUtils.hasText(name) || StringUtils.hasText(phone)) {
            return false;
        }
        String found = phoneOfName(name);
        if (!StringUtils.hasText(found)) {
            return false;
        }
        setter.accept(found);
        return true;
    }

    private UserBrief userOf(Long userId) {
        if (userId == null || jdbcTemplate == null) {
            return null;
        }
        try {
            List<UserBrief> rows = jdbcTemplate.query(
                """
                SELECT nick_name, user_name, phonenumber FROM sys_user
                WHERE user_id = ? AND del_flag = '0'
                LIMIT 1
                """,
                (rs, i) -> new UserBrief(
                    firstText(rs.getString("nick_name"), rs.getString("user_name")),
                    rs.getString("phonenumber") == null ? "" : rs.getString("phonenumber").trim()),
                userId);
            return rows.isEmpty() ? null : rows.get(0);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String firstText(String primary, String fallback) {
        if (StringUtils.hasText(primary)) {
            return primary.trim();
        }
        return StringUtils.hasText(fallback) ? fallback.trim() : "";
    }

    private record UserBrief(String name, String phone) {
    }

    public static String namePhone(String name, String phone) {
        String n = name == null ? "" : name.trim();
        String p = phone == null ? "" : phone.trim();
        if (!StringUtils.hasText(n) && !StringUtils.hasText(p)) {
            return "-";
        }
        if (!StringUtils.hasText(p)) {
            return n;
        }
        if (!StringUtils.hasText(n)) {
            return p;
        }
        return n + "（" + p + "）";
    }

    public static boolean hasAttachments(String raw) {
        if (!StringUtils.hasText(raw)) {
            return false;
        }
        for (String part : raw.split("[,;\\s]+")) {
            if (StringUtils.hasText(part)) {
                return true;
            }
        }
        return false;
    }
}
