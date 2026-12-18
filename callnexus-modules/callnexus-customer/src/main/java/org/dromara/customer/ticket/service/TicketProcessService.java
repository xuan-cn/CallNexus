package org.dromara.customer.ticket.service;

import org.dromara.customer.ticket.domain.request.TicketInternalNodeRequest;
import org.dromara.customer.ticket.domain.request.TicketProcessActionRequest;
import org.dromara.customer.ticket.domain.response.TicketProcessEventResponse;
import org.dromara.customer.ticket.domain.response.TicketResponse;

import java.util.List;

public interface TicketProcessService {
    TicketResponse applyAction(Long ticketId, TicketProcessActionRequest request);

    /** 内部工单固定节点推进（不上工作流） */
    TicketResponse advanceInternalNode(Long ticketId, TicketInternalNodeRequest request);

    List<TicketProcessEventResponse> listEvents(Long ticketId);

    /** 从文本抽取满意度/客户意见（规则启发式，可被人工覆盖） */
    TicketResponse extractOpinion(Long ticketId, String sourceText);

    /**
     * 智能体外呼写回过程事件，并在结束时同步二级办理满意度/用户意见。
     * @param visitStatus IN_PROGRESS | DONE | FAILED | INCOMPLETE
     */
    void recordAiCallback(Long ticketId, String visitStatus, String satisfaction, String opinion, String resultLabel);
}
