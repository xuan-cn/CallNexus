package org.dromara.customer.ticket.listener;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.ai.service.AiTicketDraftReviewService;
import org.dromara.customer.ticket.event.TicketCreatedNoticeEvent;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.util.StringUtils;

/** 坐席工作台按通话建单后，关闭该通话仍待确认的智能体草稿。 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AiTicketDraftCallCreatedListener {

    private final AiTicketDraftReviewService draftReviewService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onTicketCreated(TicketCreatedNoticeEvent event) {
        if (event == null || event.ticketId() == null || !StringUtils.hasText(event.sourceCallId())) {
            return;
        }
        try {
            draftReviewService.markCreatedByCall(event.sourceCallId(), event.ticketId());
        } catch (Exception exception) {
            log.warn("close AI ticket draft after agent submit failed, ticketId={}, sourceCallId={}",
                event.ticketId(), event.sourceCallId(), exception);
        }
    }
}
