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
    public static final String COMPLETED = "处理完毕";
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

    /** 流程顺序（回访触发「到达或之后」按此比较） */
    public static final List<String> FLOW_ORDER = List.of(
        PENDING_SIGN, SIGNED, ASSIGNED, ARRIVED, PROCESSING, COMPLETED, REPORTED, CLOSED);

    /** 业务配置可选的分流触发节点 */
    public static final List<String> VISIT_TRIGGER_OPTIONS = List.of(
        PROCESSING, REPORTED, CLOSED);

    /** 本侧可办结/回访的二级节点 */
    public static final List<String> READY_FOR_CLOSE_OR_VISIT = List.of(REPORTED, CLOSED, CLOSED_ALT);

    /** 列表「当前节点」精确筛选允许值 */
    public static final Set<String> LIST_NODE_FILTERS = Set.of(
        PENDING_SIGN, SIGNED, ASSIGNED, ARRIVED, PROCESSING, COMPLETED, REPORTED, CLOSED, CLOSED_ALT, TERMINATED);

    public static boolean isReadyForCloseOrVisit(String status) {
        return isAtOrAfter(status, REPORTED);
    }

    public static boolean isClosed(String status) {
        String normalized = normalize(status);
        return CLOSED.equals(normalized) || CLOSED_ALT.equals(normalized) || normalized.contains(CLOSED);
    }

    /**
     * 当前二级状态是否已到达（含之后）配置的触发节点。
     * 兼容「xxx上报」「已办结」等带前后缀文案。
     */
    public static boolean isAtOrAfter(String status, String triggerStatus) {
        String current = normalize(status);
        String trigger = normalizeTrigger(triggerStatus);
        if (current.isEmpty() || trigger.isEmpty()) {
            return false;
        }
        if (current.equals(trigger) || current.contains(trigger) || trigger.contains(current)) {
            return true;
        }
        int currentIdx = flowIndex(current);
        int triggerIdx = flowIndex(trigger);
        if (currentIdx < 0 || triggerIdx < 0) {
            return false;
        }
        return currentIdx >= triggerIdx;
    }

    public static String normalizeTrigger(String triggerStatus) {
        String value = normalize(triggerStatus);
        if (value.isEmpty() || "REPORT".equalsIgnoreCase(value)) {
            return REPORTED;
        }
        if ("RESOLVED".equalsIgnoreCase(value)) {
            return CLOSED;
        }
        if (CLOSED_ALT.equals(value)) {
            return CLOSED;
        }
        for (String option : VISIT_TRIGGER_OPTIONS) {
            if (option.equals(value) || value.contains(option)) {
                return option;
            }
        }
        for (String stage : FLOW_ORDER) {
            if (stage.equals(value) || value.contains(stage)) {
                return stage;
            }
        }
        return REPORTED;
    }

    private static int flowIndex(String status) {
        String normalized = normalize(status);
        if (CLOSED_ALT.equals(normalized) || normalized.contains(CLOSED)) {
            return FLOW_ORDER.indexOf(CLOSED);
        }
        for (int i = 0; i < FLOW_ORDER.size(); i++) {
            String stage = FLOW_ORDER.get(i);
            if (stage.equals(normalized) || normalized.contains(stage)) {
                return i;
            }
        }
        return -1;
    }

    private static String normalize(String status) {
        return status == null ? "" : status.trim();
    }
}
