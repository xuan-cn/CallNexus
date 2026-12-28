package org.dromara.customer.ticket.support;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Formal ticket handle path: SECONDARY push vs INTERNAL nodes.
 * Internal flow:
 * 派单 → 待签收 → 已签收 → 派工 → 进场 → 处理中 → 处理完毕 → 上报 → 办结
 */
public final class TicketHandlePaths {

    public static final String SECONDARY = "SECONDARY";
    public static final String INTERNAL = "INTERNAL";

    /** 客户侧业务管理员：可查看全部内部工单。转办部门办理中间环节，坐席部门负责创建与办结。 */
    public static final String BIZ_ADMIN_ROLE_KEY = "bizadmin";

    /** Exact system dept name that triggers secondary push. */
    public static final String PIPE_NETWORK_DEPT_NAME = "管网管理部";

    public static final String NODE_DISPATCH_TICKET = "派单";
    public static final String NODE_PENDING_SIGN = "待签收";
    public static final String NODE_SIGNED = "已签收";
    public static final String NODE_DISPATCHED = "派工";
    public static final String NODE_ARRIVED = "进场";
    public static final String NODE_PROCESSING = "处理中";
    public static final String NODE_COMPLETED = "处理完毕";
    public static final String NODE_REPORTED = "上报";
    public static final String NODE_CLOSED = "办结";

    /** @deprecated legacy alias; normalize to NODE_PENDING_SIGN */
    public static final String NODE_PENDING_ACCEPT = NODE_PENDING_SIGN;
    /** @deprecated legacy */
    public static final String NODE_PENDING_APPROVE = "待审批";
    /** @deprecated legacy */
    public static final String NODE_REJECTED = "已驳回";

    public static final List<String> INTERNAL_STEPS = List.of(
        NODE_DISPATCH_TICKET,
        NODE_PENDING_SIGN,
        NODE_SIGNED,
        NODE_DISPATCHED,
        NODE_ARRIVED,
        NODE_PROCESSING,
        NODE_COMPLETED,
        NODE_REPORTED,
        NODE_CLOSED
    );

    public static final Set<String> INTERNAL_ACTIONS = Set.of(
        "SIGN", "ACCEPT", "DISPATCH", "ARRIVE", "PROCESS", "COMPLETE", "REPORT", "CLOSE", "FOLLOW"
    );

    private TicketHandlePaths() {
    }

    public static boolean isPipeNetworkDept(String deptName) {
        return deptName != null && PIPE_NETWORK_DEPT_NAME.equals(deptName.trim());
    }

    public static String resolveHandlePath(String assignDeptName) {
        return isPipeNetworkDept(assignDeptName) ? SECONDARY : INTERNAL;
    }

    public static boolean isInternal(String handlePath) {
        return INTERNAL.equalsIgnoreCase(normalize(handlePath));
    }

    public static boolean isSecondary(String handlePath) {
        String path = normalize(handlePath);
        return path.isEmpty() || SECONDARY.equalsIgnoreCase(path);
    }

    public static String normalize(String handlePath) {
        return handlePath == null ? "" : handlePath.trim().toUpperCase(Locale.ROOT);
    }

    /**
     * Map legacy internal node names to the current flow.
     */
    public static String normalizeInternalNode(String nodeName) {
        if (nodeName == null || nodeName.isBlank()) {
            return NODE_PENDING_SIGN;
        }
        String n = nodeName.trim();
        return switch (n) {
            case "待接单", "已驳回" -> NODE_PENDING_SIGN;
            case "待审批" -> NODE_SIGNED;
            default -> n;
        };
    }
}
