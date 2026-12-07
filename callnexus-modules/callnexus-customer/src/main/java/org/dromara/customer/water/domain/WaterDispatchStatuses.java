package org.dromara.customer.water.domain;

import java.util.List;
import java.util.Set;

/**
 * 二级办理节点文案（与供水回写的 dispatch_status 一致）。
 * 对接契约值用 Java 常量维护，不做 sys_dict；避免 Mapper/业务里散落魔法字符串。
 */
public final class WaterDispatchStatuses {

    private WaterDispatchStatuses() {
    }

    public static final String PENDING_SIGN = "待签收";
    public static final String SIGNED = "已签收";
    public static final String ASSIGNED = "派工";
    public static final String ARRIVED = "进场";
    public static final String PROCESSING = "处理中";
    public static final String REPORTED = "上报";
    public static final String CLOSED = "办结";
    /** 兼容历史办结文案 */
    public static final String CLOSED_ALT = "已办结";
    public static final String TERMINATED = "终止";

    /** 列表筛选项：尚未推二级（仅 UI，非库内节点） */
    public static final String FILTER_NOT_PUSHED = "未推送";
    /** 列表筛选项：上报及以后，本侧可办结/回访 */
    public static final String FILTER_READY_CLOSE_VISIT = "READY_CLOSE_VISIT";
    /** Mapper XML filterMode：未推送 */
    public static final String FILTER_MODE_NOT_PUSHED = "NOT_PUSHED";
    /** Mapper XML filterMode：精确节点 */
    public static final String FILTER_MODE_EXACT = "EXACT";

    /** 本侧可办结/回访的二级节点 */
    public static final List<String> READY_FOR_CLOSE_OR_VISIT = List.of(REPORTED, CLOSED, CLOSED_ALT);

    /** 列表「当前节点」精确筛选允许值 */
    public static final Set<String> LIST_NODE_FILTERS = Set.of(
        PENDING_SIGN, SIGNED, ASSIGNED, ARRIVED, PROCESSING, REPORTED, CLOSED, CLOSED_ALT, TERMINATED);

    public static boolean isReadyForCloseOrVisit(String status) {
        if (status == null || status.isBlank()) {
            return false;
        }
        String normalized = status.trim();
        return normalized.contains(REPORTED) || CLOSED.equals(normalized) || CLOSED_ALT.equals(normalized);
    }
}
