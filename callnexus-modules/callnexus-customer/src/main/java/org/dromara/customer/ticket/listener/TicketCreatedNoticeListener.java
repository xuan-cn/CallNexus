package org.dromara.customer.ticket.listener;

import lombok.extern.slf4j.Slf4j;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.common.sse.utils.SseMessageUtils;
import org.dromara.customer.ticket.event.TicketCreatedNoticeEvent;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.Map;

/** SSE notice when a new ticket is created. ASCII-only source. */
@Slf4j
@Component
public class TicketCreatedNoticeListener {

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onTicketCreated(TicketCreatedNoticeEvent event) {
        if (event == null || event.ticketId() == null) {
            return;
        }
        try {
            String ticketNo = StringUtils.hasText(event.ticketNo()) ? event.ticketNo().trim() : String.valueOf(event.ticketId());
            String kindLabel = kindLabel(event.ticketKind());
            String categoryPart = categoryPart(event.bizCategory(), event.bizTopic());
            String message = "\u65b0\u5de5\u5355 " + ticketNo + "\uff08" + kindLabel + "\uff09" + categoryPart;

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("type", "TICKET_CREATED");
            payload.put("eventId", "ticket-created:" + event.ticketId());
            payload.put("ticketId", event.ticketId().toString());
            payload.put("ticketNo", ticketNo);
            payload.put("ticketKind", event.ticketKind() == null ? "" : event.ticketKind());
            payload.put("bizCategory", event.bizCategory() == null ? "" : event.bizCategory());
            payload.put("bizTopic", event.bizTopic() == null ? "" : event.bizTopic());
            payload.put("callSource", event.callSource() == null ? "" : event.callSource());
            payload.put("createBy", event.createBy() == null ? "" : event.createBy().toString());
            payload.put("message", message);

            SseMessageUtils.publishAll(JsonUtils.toJsonString(payload));
        } catch (Exception exception) {
            log.warn("send ticket-created notice failed, ticketId={}", event.ticketId(), exception);
        }
    }

    private static String kindLabel(String ticketKind) {
        String key = ticketKind == null ? "" : ticketKind.trim().toLowerCase();
        if ("simple".equals(key) || "feedback".equals(key)) {
            return "\u7b80\u6613\u5de5\u5355";
        }
        return "\u6b63\u5f0f\u5de5\u5355";
    }

    private static String categoryPart(String bizCategory, String bizTopic) {
        String category = bizCategory == null ? "" : bizCategory.trim();
        String topic = bizTopic == null ? "" : bizTopic.trim();
        if (!category.isEmpty() && !topic.isEmpty()) {
            return " \u00b7 " + category + "/" + topic;
        }
        if (!category.isEmpty()) {
            return " \u00b7 " + category;
        }
        if (!topic.isEmpty()) {
            return " \u00b7 " + topic;
        }
        return "";
    }
}
