package org.dromara.outbound.service.impl;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.customer.ticket.event.TicketAiVisitArmRequested;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Slf4j
@Component
@RequiredArgsConstructor
public class TicketAiVisitArmListener {
    private final TicketCallbackService callbacks;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onTicketAiVisitArmRequested(TicketAiVisitArmRequested event) {
        if (event == null || event.ticketId() == null || event.tenantId() == null || event.tenantId().isBlank()) {
            return;
        }
        try {
            TenantHelper.dynamic(event.tenantId(), () -> callbacks.armAiVisitCallback(event.ticketId(), true));
        } catch (RuntimeException exception) {
            log.warn("智能体回访自动入队失败，tenantId={}，ticketId={}，error={}",
                event.tenantId(), event.ticketId(), exception.getMessage());
        }
    }
}
