package org.dromara.customer.ticket.listener;

import lombok.extern.slf4j.Slf4j;
import org.dromara.ai.event.AiTicketDraftReadyNoticeEvent;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.common.sse.utils.SseMessageUtils;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.Map;

/** SSE notice for pending AI ticket drafts. */
@Slf4j
@Component
public class AiTicketDraftReadyNoticeListener {

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onDraftReady(AiTicketDraftReadyNoticeEvent event) {
        if (event == null || event.draftId() == null) {
            return;
        }
        try {
            String title = StringUtils.hasText(event.title()) ? event.title().trim() : ("draft#" + event.draftId());
            String phone = StringUtils.hasText(event.callerNumber()) ? event.callerNumber().trim() : "";
            String statusLabel = statusLabel(event.status());
            String message = "\u65b0\u667a\u80fd\u4f53\u8349\u7a3f\u5f85\u5904\u7406\uff1a" + title
                + (phone.isEmpty() ? "" : "\uff08" + phone + "\uff09")
                + " \u00b7 " + statusLabel;

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("type", "AI_TICKET_DRAFT_READY");
            payload.put("eventId", "ai-draft-ready:" + event.draftId()
                + ":" + (event.version() == null ? 0 : event.version()));
            payload.put("draftId", event.draftId().toString());
            payload.put("title", title);
            payload.put("callerNumber", phone);
            payload.put("status", event.status() == null ? "" : event.status());
            payload.put("sourceCallId", event.sourceCallId() == null ? "" : event.sourceCallId());
            payload.put("message", message);

            SseMessageUtils.publishAll(JsonUtils.toJsonString(payload));
        } catch (Exception exception) {
            log.warn("send AI draft notice failed, draftId={}", event.draftId(), exception);
        }
    }

    private static String statusLabel(String status) {
        String key = status == null ? "" : status.trim().toUpperCase();
        return switch (key) {
            case "LOW_CONFIDENCE" -> "\u4f4e\u7f6e\u4fe1\u5ea6";
            case "PENDING_REVIEW" -> "\u5f85\u5ba1\u6838";
            default -> "\u5f85\u5904\u7406";
        };
    }
}