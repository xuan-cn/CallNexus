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

/**
 * 新工单站内通知：在线坐席通过 SSE 收到铃铛提醒。
 */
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
            String message = "新工单 " + ticketNo + "（" + kindLabel + "）" + categoryPart;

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
            log.warn("发送新工单站内通知失败，ticketId={}", event.ticketId(), exception);
        }
    }

    private static String kindLabel(String ticketKind) {
        String key = ticketKind == null ? "" : ticketKind.trim().toLowerCase();
        if ("simple".equals(key) || "feedback".equals(key)) {
            return "简易工单";
        }
        return "正式工单";
    }

    private static String categoryPart(String bizCategory, String bizTopic) {
        String category = bizCategory == null ? "" : bizCategory.trim();
        String topic = bizTopic == null ? "" : bizTopic.trim();
        if (!category.isEmpty() && !topic.isEmpty()) {
            return " · " + category + "/" + topic;
        }
        if (!category.isEmpty()) {
            return " · " + category;
        }
        if (!topic.isEmpty()) {
            return " · " + topic;
        }
        return "";
    }
}
