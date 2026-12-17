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

/**
 * 智能体草稿待审站内通知：在线坐席 SSE 铃铛提醒，引导去「智能体草稿」处理。
 */
@Slf4j
@Component
public class AiTicketDraftReadyNoticeListener {

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onDraftReady(AiTicketDraftReadyNoticeEvent event) {
        if (event == null || event.draftId() == null) {
            return;
        }
        try {
            String title = StringUtils.hasText(event.title()) ? event.title().trim() : ("草稿#" + event.draftId());
            String phone = StringUtils.hasText(event.callerNumber()) ? event.callerNumber().trim() : "";
            String statusLabel = statusLabel(event.status());
            String message = "新智能体草稿待处理：" + title
                + (phone.isEmpty() ? "" : "（" + phone + "）")
                + " · " + statusLabel;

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
            log.warn("发送智能体草稿站内通知失败，draftId={}", event.draftId(), exception);
        }
    }

    private static String statusLabel(String status) {
        String key = status == null ? "" : status.trim().toUpperCase();
        return switch (key) {
            case "LOW_CONFIDENCE" -> "低置信度";
            case "PENDING_REVIEW" -> "待审核";
            default -> "待处理";
        };
    }
}
