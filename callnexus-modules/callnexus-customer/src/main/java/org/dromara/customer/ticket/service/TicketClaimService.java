package org.dromara.customer.ticket.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.customer.ticket.domain.Ticket;
import org.dromara.customer.ticket.mapper.TicketMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.Date;

/**
 * 工单认领：先进处理页占用，关键写操作互斥。
 */
@Service
@RequiredArgsConstructor
public class TicketClaimService {

    private final TicketMapper ticketMapper;

    /**
     * 当前用户尝试认领：无人占用则占用；本人已占用则刷新；他人已占用则保持原状。
     */
    @Transactional(rollbackFor = Exception.class)
    public Ticket claim(Long ticketId) {
        Ticket ticket = requireTicket(ticketId);
        Long userId = LoginHelper.getUserId();
        if (userId == null) {
            throw new ServiceException("请先登录后再处理工单");
        }
        if (ticket.getClaimUserId() != null && ticket.getClaimUserId().equals(userId)) {
            return ticket;
        }
        String name = currentDisplayName();
        Date now = new Date();
        int updated = ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
            .eq(Ticket::getId, ticketId)
            .and(w -> w.isNull(Ticket::getClaimUserId).or().eq(Ticket::getClaimUserId, userId))
            .set(Ticket::getClaimUserId, userId)
            .set(Ticket::getClaimUserName, name)
            .set(Ticket::getClaimAt, now));
        ticket = requireTicket(ticketId);
        if (updated == 0 && ticket.getClaimUserId() != null && !ticket.getClaimUserId().equals(userId)) {
            return ticket;
        }
        return ticket;
    }

    public void assertWritable(Long ticketId) {
        assertWritable(requireTicket(ticketId));
    }

    public void assertWritable(Ticket ticket) {
        if (ticket == null) {
            throw new ServiceException("工单不存在");
        }
        Long userId = LoginHelper.getUserId();
        if (userId == null) {
            throw new ServiceException("请先登录后再操作工单");
        }
        if (ticket.getClaimUserId() == null) {
            // 未认领时，写操作顺带占用，避免绕过处理页
            claim(ticket.getId());
            return;
        }
        if (!ticket.getClaimUserId().equals(userId)) {
            String who = StringUtils.hasText(ticket.getClaimUserName()) ? ticket.getClaimUserName() : "其他坐席";
            throw new ServiceException("工单已被「" + who + "」认领处理，您当前为只读");
        }
    }

    public boolean isClaimedByMe(Ticket ticket) {
        if (ticket == null || ticket.getClaimUserId() == null) {
            return false;
        }
        Long userId = LoginHelper.getUserId();
        return userId != null && userId.equals(ticket.getClaimUserId());
    }

    private Ticket requireTicket(Long ticketId) {
        if (ticketId == null) {
            throw new ServiceException("工单不存在");
        }
        Ticket ticket = ticketMapper.selectById(ticketId);
        if (ticket == null) {
            throw new ServiceException("工单不存在");
        }
        return ticket;
    }

    private static String currentDisplayName() {
        try {
            var user = LoginHelper.getLoginUser();
            if (user != null && StringUtils.hasText(user.getNickname())) {
                return user.getNickname().trim();
            }
        } catch (Exception ignored) {
            // fall through
        }
        String username = LoginHelper.getUsername();
        return StringUtils.hasText(username) ? username : "坐席";
    }
}
