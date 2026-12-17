package org.dromara.customer.ticket.service;

import org.dromara.customer.ticket.domain.request.CreateTicketRequest;
import org.dromara.customer.ticket.domain.request.TicketCloseRequest;
import org.dromara.customer.ticket.domain.request.TicketPageQuery;
import org.dromara.customer.ticket.domain.request.UpdateTicketDeadlineRequest;
import org.dromara.customer.ticket.domain.request.UpdateTicketUrgencyRequest;
import org.dromara.customer.ticket.domain.response.TicketResponse;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;

public interface TicketApplicationService {
    TableDataInfo<TicketResponse> page(TicketPageQuery query, PageQuery pageQuery);
    TicketResponse get(Long id);
    /** 进处理页自动认领；若已被他人认领则原样返回 */
    TicketResponse claim(Long id);
    Long create(CreateTicketRequest request);
    void submit(Long id);
    void resolveDirectly(Long id);
    void resolveDirectly(Long id, TicketCloseRequest request);
    void close(Long id);
    void updateDeadline(Long id, UpdateTicketDeadlineRequest request);
    void updateUrgency(Long id, UpdateTicketUrgencyRequest request);
}
