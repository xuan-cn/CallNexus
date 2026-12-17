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

/** Ticket claim lock for process-page write mutual exclusion. ASCII-only source. */
@Service
@RequiredArgsConstructor
public class TicketClaimService {

    private final TicketMapper ticketMapper;

    @Transactional(rollbackFor = Exception.class)
    public Ticket claim(Long ticketId) {
        Ticket ticket = requireTicket(ticketId);
        Long userId = LoginHelper.getUserId();
        if (userId == null) {
            throw new ServiceException("\u8bf7\u5148\u767b\u5f55\u540e\u518d\u5904\u7406\u5de5\u5355");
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
            throw new ServiceException("\u5de5\u5355\u4e0d\u5b58\u5728");
        }
        Long userId = LoginHelper.getUserId();
        if (userId == null) {
            throw new ServiceException("\u8bf7\u5148\u767b\u5f55\u540e\u518d\u64cd\u4f5c\u5de5\u5355");
        }
        if (ticket.getClaimUserId() == null) {
            claim(ticket.getId());
            return;
        }
        if (!ticket.getClaimUserId().equals(userId)) {
            String who = StringUtils.hasText(ticket.getClaimUserName())
                ? ticket.getClaimUserName()
                : "\u5176\u4ed6\u5750\u5e2d";
            throw new ServiceException(
                "\u5de5\u5355\u5df2\u88ab\u300c" + who + "\u300d\u8ba4\u9886\u5904\u7406\uff0c\u60a8\u5f53\u524d\u4e3a\u53ea\u8bfb");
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
            throw new ServiceException("\u5de5\u5355\u4e0d\u5b58\u5728");
        }
        Ticket ticket = ticketMapper.selectById(ticketId);
        if (ticket == null) {
            throw new ServiceException("\u5de5\u5355\u4e0d\u5b58\u5728");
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
        return StringUtils.hasText(username) ? username : "\u5750\u5e2d";
    }
}
