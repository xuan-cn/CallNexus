package org.dromara.customer.water.support;

import org.dromara.customer.ticket.domain.Ticket;
import org.springframework.util.StringUtils;

/**
 * 供水回访分流相关的工单判定与展示文案（供办结校验、过程记录、对接同步复用）。
 */
public final class WaterVisitSupport {
    private WaterVisitSupport() {
    }

    /** 空类型按正式单处理，与前端 process.vue / 列表筛选一致 */
    public static boolean isFormalTicket(Ticket ticket) {
        if (ticket == null) {
            return false;
        }
        String kind = ticket.getTicketKind();
        return !StringUtils.hasText(kind) || "formal".equalsIgnoreCase(kind.trim());
    }

    /** 未选择或「暂不」视为尚未完成回访分流 */
    public static boolean isVisitUnset(String visitMode) {
        return !StringUtils.hasText(visitMode) || "NONE".equalsIgnoreCase(visitMode.trim());
    }

    public static String modeLabel(String visitMode) {
        String mode = visitMode == null ? "" : visitMode.trim().toUpperCase();
        return switch (mode) {
            case "MANUAL" -> "\u4eba\u5de5\u56de\u8bbf";
            case "AI" -> "\u667a\u80fd\u56de\u8bbf";
            case "NONE" -> "\u6682\u4e0d\u56de\u8bbf";
            default -> "\u672a\u6307\u5b9a";
        };
    }

    public static String normalizeChannel(String channel) {
        return "AI".equalsIgnoreCase(channel == null ? "" : channel.trim()) ? "AI" : "MANUAL";
    }
}
