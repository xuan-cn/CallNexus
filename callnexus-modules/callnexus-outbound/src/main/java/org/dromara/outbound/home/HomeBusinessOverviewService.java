package org.dromara.outbound.home;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.dromara.ai.domain.AiRealtimeCallSession;
import org.dromara.ai.mapper.AiRealtimeCallSessionMapper;
import org.dromara.call.domain.CallSession;
import org.dromara.call.domain.VoiceMailMessage;
import org.dromara.call.mapper.CallSessionMapper;
import org.dromara.call.mapper.VoiceMailMessageMapper;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.customer.customer.domain.Customer;
import org.dromara.customer.customer.domain.CustomerAssignment;
import org.dromara.customer.customer.mapper.CustomerAssignmentMapper;
import org.dromara.customer.customer.mapper.CustomerMapper;
import org.dromara.customer.ticket.domain.Ticket;
import org.dromara.customer.ticket.domain.TicketStatus;
import org.dromara.customer.ticket.mapper.TicketMapper;
import org.dromara.customer.ticket.support.GovTicketSourceFilter;
import org.dromara.customer.ticket.support.TicketHandlePaths;
import org.dromara.customer.water.domain.WaterDispatchStatuses;
import org.dromara.customer.water.domain.WaterTicketDispatch;
import org.dromara.customer.water.mapper.WaterTicketDispatchMapper;
import org.dromara.outbound.domain.OutboundMember;
import org.dromara.outbound.domain.response.AutoOutboundTaskResponse;
import org.dromara.outbound.domain.response.OutboundTaskResponse;
import org.dromara.outbound.mapper.OutboundMemberMapper;
import org.dromara.outbound.service.AutoOutboundTaskService;
import org.dromara.outbound.service.OutboundTaskService;
import org.dromara.outbound.service.impl.TicketCallbackService;
import org.dromara.system.domain.vo.SysMenuVo;
import org.dromara.system.service.ISysMenuService;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 系统首页业务概览聚合：话务、工单分类/节点、智能体。
 */
@Service
@RequiredArgsConstructor
public class HomeBusinessOverviewService {

    private final CustomerMapper customerMapper;
    private final CustomerAssignmentMapper customerAssignmentMapper;
    private final TicketMapper ticketMapper;
    private final GovTicketSourceFilter govTicketSourceFilter;
    private final WaterTicketDispatchMapper waterTicketDispatchMapper;
    private final CallSessionMapper callSessionMapper;
    private final VoiceMailMessageMapper voiceMailMessageMapper;
    private final AiRealtimeCallSessionMapper aiRealtimeCallSessionMapper;
    private final OutboundMemberMapper outboundMemberMapper;
    private final OutboundTaskService outboundTaskService;
    private final AutoOutboundTaskService autoOutboundTaskService;
    private final ISysMenuService menuService;

    /** 首页「工单·按节点」展示顺序（与正式工单列表筛选项一致） */
    private static final List<String> HOME_TICKET_NODES = List.of(
        WaterDispatchStatuses.FILTER_NOT_PUSHED,
        WaterDispatchStatuses.PENDING_SIGN,
        WaterDispatchStatuses.SIGNED,
        WaterDispatchStatuses.ASSIGNED,
        WaterDispatchStatuses.ARRIVED,
        WaterDispatchStatuses.PROCESSING,
        WaterDispatchStatuses.REPORTED,
        WaterDispatchStatuses.CLOSED,
        WaterDispatchStatuses.TERMINATED
    );

    public HomeBusinessOverviewResponse overview(String beginDate, String endDate) {
        ZoneId zone = ZoneId.systemDefault();
        LocalDate begin = parseDate(beginDate, LocalDate.now());
        LocalDate end = parseDate(endDate, begin);
        if (end.isBefore(begin)) {
            end = begin;
        }
        LocalDateTime rangeStart = begin.atStartOfDay();
        LocalDateTime rangeEndExclusive = end.plusDays(1).atStartOfDay();
        Date rangeStartDate = Date.from(rangeStart.atZone(zone).toInstant());
        Date rangeEndDate = Date.from(rangeEndExclusive.atZone(zone).toInstant());

        HomeBusinessOverviewResponse response = new HomeBusinessOverviewResponse();
        HomeMenuScope scope = resolveMenuScope();
        if (scope.ticket()) {
            fillTicket(response, rangeStartDate, rangeEndDate);
        }
        if (scope.callRecord()) {
            fillCall(response, rangeStart, rangeEndExclusive, rangeStartDate, rangeEndDate);
        }
        if (scope.callRecord() || scope.aiDraft()) {
            fillAi(response, rangeStart, rangeEndExclusive, rangeStartDate, rangeEndDate);
            if (!scope.callRecord()) {
                response.setAiAnswerCount(0);
                response.setAiTransferCount(0);
            }
        }
        return response;
    }

    /**
     * 首页数据跟当前账号菜单走：没授权的业务块不汇总。
     * 工单菜单权限标识为空，所以按菜单 path 判断，而不是 perms。
     */
    private HomeMenuScope resolveMenuScope() {
        Long userId = LoginHelper.getUserId();
        List<SysMenuVo> menus = menuService.selectMenuList(userId);
        boolean ticket = false;
        boolean callRecord = false;
        boolean aiDraft = false;
        if (menus != null) {
            for (SysMenuVo menu : menus) {
                if (menu == null || !"C".equals(menu.getMenuType()) || !"0".equals(menu.getStatus())) {
                    continue;
                }
                String path = menu.getPath() == null ? "" : menu.getPath().trim();
                String component = menu.getComponent() == null ? "" : menu.getComponent().trim();
                if ("callcenter/ticket/index".equals(component)
                    && ("ticket".equals(path)
                    || "ticket-simple".equals(path)
                    || "ticket-all".equals(path)
                    || "ticket-internal".equals(path)
                    || "ticket-gov".equals(path))) {
                    ticket = true;
                }
                if ("ticket-ai-drafts".equals(path) && "callcenter/ticket/index".equals(component)) {
                    aiDraft = true;
                }
                if ("call-record".equals(path) && "callcenter/call-record/index".equals(component)) {
                    callRecord = true;
                }
            }
        }
        return new HomeMenuScope(ticket, callRecord, aiDraft);
    }

    private record HomeMenuScope(boolean ticket, boolean callRecord, boolean aiDraft) {
    }

    private void fillCustomer(HomeBusinessOverviewResponse response, Date rangeStart, Date rangeEnd) {
        try {
            long total = nz(customerMapper.selectCount(new LambdaQueryWrapper<>()));
            long periodNew = nz(customerMapper.selectCount(new LambdaQueryWrapper<Customer>()
                .ge(Customer::getCreateTime, rangeStart)
                .lt(Customer::getCreateTime, rangeEnd)));
            Set<Long> assignedIds = loadAssignedCustomerIds();
            long unassigned = assignedIds.isEmpty()
                ? total
                : nz(customerMapper.selectCount(new LambdaQueryWrapper<Customer>()
                    .notIn(Customer::getId, assignedIds)));
            response.setCustomerTotal(total);
            response.setCustomerPeriodNew(periodNew);
            response.setCustomerUnassigned(Math.max(0, unassigned));
        } catch (Exception ignored) {
            // keep zeros
        }
    }

    private void fillTicket(HomeBusinessOverviewResponse response, Date rangeStart, Date rangeEnd) {
        try {
            long open = countTicket(TicketStatus.OPEN);
            long processing = countTicket(TicketStatus.PROCESSING);
            long resolved = countTicket(TicketStatus.RESOLVED);
            long closed = countTicket(TicketStatus.CLOSED);
            long simple = nz(ticketMapper.selectCount(new LambdaQueryWrapper<Ticket>()
                .and(w -> w.eq(Ticket::getTicketKind, "simple")
                    .or()
                    .eq(Ticket::getTicketKind, "feedback"))));
            long formal = nz(ticketMapper.selectCount(formalKindWrapper()));
            long formalInternal = nz(ticketMapper.selectCount(formalKindWrapper()
                .eq(Ticket::getHandlePath, TicketHandlePaths.INTERNAL)));
            // 二级：显式 SECONDARY，或历史空 handle_path（默认推二级）
            long formalSecondary = Math.max(0, formal - formalInternal);
            // Same rule as gov ticket list: template custom source options + form_data.
            long gov = nz(govTicketSourceFilter.countAll());
            long periodNew = nz(ticketMapper.selectCount(new LambdaQueryWrapper<Ticket>()
                .ge(Ticket::getCreateTime, rangeStart)
                .lt(Ticket::getCreateTime, rangeEnd)));
            response.setTicketOpen(open);
            response.setTicketProcessing(processing);
            response.setTicketResolved(resolved);
            response.setTicketClosed(closed);
            response.setTicketSimple(simple);
            response.setTicketFormal(formal);
            response.setTicketFormalSecondary(formalSecondary);
            response.setTicketFormalInternal(formalInternal);
            response.setTicketGov(gov);
            response.setTicketTotal(open + processing + resolved + closed);
            response.setTicketPeriodNew(periodNew);
            // 待回访：已选回访方式且状态为待回访/进行中/失败
            response.setTicketVisitPending(nz(ticketMapper.selectCount(new LambdaQueryWrapper<Ticket>()
                .in(Ticket::getVisitMode, "AI", "MANUAL")
                .in(Ticket::getVisitStatus, "PENDING", "IN_PROGRESS", "FAILED", "INCOMPLETE"))));
            // 待流转：正式单仍待处理（二级未推送/待签收 + 内部待签收等）
            response.setTicketFlowPending(nz(ticketMapper.selectCount(formalKindWrapper()
                .eq(Ticket::getTicketStatus, TicketStatus.OPEN))));
            // 待办结：处理中
            response.setTicketResolvePending(processing);
            response.setTicketNodes(countFormalTicketNodes());
        } catch (Exception ignored) {
            // keep zeros
        }
    }

    private LambdaQueryWrapper<Ticket> formalKindWrapper() {
        return new LambdaQueryWrapper<Ticket>()
            .and(w -> w.eq(Ticket::getTicketKind, "formal")
                .or()
                .isNull(Ticket::getTicketKind)
                .or()
                .eq(Ticket::getTicketKind, ""));
    }

    /**
     * 正式工单按「当前节点」计数（二级看派单状态，内部看本系统节点）。
     */
    private List<HomeBusinessOverviewResponse.TicketNodeCount> countFormalTicketNodes() {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String node : HOME_TICKET_NODES) {
            counts.put(node, 0L);
        }
        List<Ticket> formals = ticketMapper.selectList(formalKindWrapper()
            .select(Ticket::getId, Ticket::getExternalTicketNo, Ticket::getHandlePath, Ticket::getCurrentNodeName));
        if (formals == null || formals.isEmpty()) {
            return toNodeCounts(counts);
        }
        Map<Long, String> statusByTicket = new HashMap<>();
        List<WaterTicketDispatch> dispatches = waterTicketDispatchMapper.selectList(
            new LambdaQueryWrapper<WaterTicketDispatch>()
                .select(WaterTicketDispatch::getTicketId, WaterTicketDispatch::getDispatchStatus)
                .isNotNull(WaterTicketDispatch::getTicketId));
        if (dispatches != null) {
            for (WaterTicketDispatch row : dispatches) {
                if (row.getTicketId() == null) {
                    continue;
                }
                String status = row.getDispatchStatus() == null ? "" : row.getDispatchStatus().trim();
                if (!status.isEmpty()) {
                    statusByTicket.put(row.getTicketId(), status);
                }
            }
        }
        for (Ticket ticket : formals) {
            String node;
            if (TicketHandlePaths.isInternal(ticket.getHandlePath())) {
                node = resolveInternalDisplayNode(ticket.getCurrentNodeName());
            } else {
                node = resolveDisplayNode(statusByTicket.get(ticket.getId()), ticket.getExternalTicketNo());
            }
            counts.merge(node, 1L, Long::sum);
        }
        return toNodeCounts(counts);
    }

    private String resolveInternalDisplayNode(String currentNodeName) {
        String node = TicketHandlePaths.normalizeInternalNode(
            currentNodeName == null ? "" : currentNodeName.trim());
        if ("终止".equals(node) || node.contains("终止")) {
            return WaterDispatchStatuses.TERMINATED;
        }
        if (TicketHandlePaths.NODE_CLOSED.equals(node) || node.contains("办结")) {
            return WaterDispatchStatuses.CLOSED;
        }
        for (String stage : WaterDispatchStatuses.FLOW_ORDER) {
            if (stage.equals(node) || node.contains(stage)) {
                return stage;
            }
        }
        return StringUtils.isNotBlank(node) ? node : WaterDispatchStatuses.PENDING_SIGN;
    }

    private String resolveDisplayNode(String dispatchStatus, String externalTicketNo) {
        String status = dispatchStatus == null ? "" : dispatchStatus.trim();
        if (status.isEmpty()) {
            return StringUtils.isNotBlank(externalTicketNo)
                ? WaterDispatchStatuses.PENDING_SIGN
                : WaterDispatchStatuses.FILTER_NOT_PUSHED;
        }
        if (WaterDispatchStatuses.isClosed(status)) {
            return WaterDispatchStatuses.CLOSED;
        }
        if (WaterDispatchStatuses.TERMINATED.equals(status) || status.contains(WaterDispatchStatuses.TERMINATED)) {
            return WaterDispatchStatuses.TERMINATED;
        }
        for (String stage : WaterDispatchStatuses.FLOW_ORDER) {
            if (stage.equals(status) || status.contains(stage)) {
                return stage;
            }
        }
        // 未知节点仍展示，避免漏数
        return status;
    }

    private List<HomeBusinessOverviewResponse.TicketNodeCount> toNodeCounts(Map<String, Long> counts) {
        Set<String> known = new HashSet<>(HOME_TICKET_NODES);
        List<HomeBusinessOverviewResponse.TicketNodeCount> ordered = new ArrayList<>();
        for (String node : HOME_TICKET_NODES) {
            ordered.add(new HomeBusinessOverviewResponse.TicketNodeCount(node, counts.getOrDefault(node, 0L)));
        }
        for (Map.Entry<String, Long> entry : counts.entrySet()) {
            if (!known.contains(entry.getKey())) {
                ordered.add(new HomeBusinessOverviewResponse.TicketNodeCount(
                    entry.getKey(), entry.getValue() == null ? 0L : entry.getValue()));
            }
        }
        return ordered;
    }

    private void fillAi(HomeBusinessOverviewResponse response,
                        LocalDateTime rangeStart,
                        LocalDateTime rangeEndExclusive,
                        Date rangeStartDate,
                        Date rangeEndDate) {
        try {
            response.setAiAnswerCount(countAiSessions(rangeStart, rangeEndExclusive, rangeStartDate, rangeEndDate));
            response.setAiTransferCount(countAiTransfers(rangeStart, rangeEndExclusive, rangeStartDate, rangeEndDate));
            response.setAiTicketCount(nz(ticketMapper.selectCount(new LambdaQueryWrapper<Ticket>()
                .ge(Ticket::getCreateTime, rangeStartDate)
                .lt(Ticket::getCreateTime, rangeEndDate)
                .and(w -> w.likeRight(Ticket::getSourceType, "AI")
                    .or()
                    .isNotNull(Ticket::getAiAgentId)))));
        } catch (Exception ignored) {
            // keep zeros
        }
    }

    private long countAiSessions(LocalDateTime rangeStart, LocalDateTime rangeEndExclusive,
                                 Date rangeStartDate, Date rangeEndDate) {
        Long byConnected = aiRealtimeCallSessionMapper.selectCount(new LambdaQueryWrapper<AiRealtimeCallSession>()
            .ge(AiRealtimeCallSession::getConnectedAt, rangeStart)
            .lt(AiRealtimeCallSession::getConnectedAt, rangeEndExclusive));
        if (byConnected != null && byConnected > 0) {
            return byConnected;
        }
        return nz(aiRealtimeCallSessionMapper.selectCount(new LambdaQueryWrapper<AiRealtimeCallSession>()
            .ge(AiRealtimeCallSession::getCreateTime, rangeStartDate)
            .lt(AiRealtimeCallSession::getCreateTime, rangeEndDate)));
    }

    private long countAiTransfers(LocalDateTime rangeStart, LocalDateTime rangeEndExclusive,
                                  Date rangeStartDate, Date rangeEndDate) {
        Long byConnected = aiRealtimeCallSessionMapper.selectCount(new LambdaQueryWrapper<AiRealtimeCallSession>()
            .ge(AiRealtimeCallSession::getConnectedAt, rangeStart)
            .lt(AiRealtimeCallSession::getConnectedAt, rangeEndExclusive)
            .and(this::aiTransferCondition));
        if (byConnected != null && byConnected > 0) {
            return byConnected;
        }
        return nz(aiRealtimeCallSessionMapper.selectCount(new LambdaQueryWrapper<AiRealtimeCallSession>()
            .ge(AiRealtimeCallSession::getCreateTime, rangeStartDate)
            .lt(AiRealtimeCallSession::getCreateTime, rangeEndDate)
            .and(this::aiTransferCondition)));
    }

    private void aiTransferCondition(LambdaQueryWrapper<AiRealtimeCallSession> w) {
        w.like(AiRealtimeCallSession::getFailureReason, "TRANSFER")
            .or()
            .eq(AiRealtimeCallSession::getSessionState, "TRANSFERRED")
            .or()
            .eq(AiRealtimeCallSession::getSessionState, "TRANSFERRING");
    }

    private void fillCall(HomeBusinessOverviewResponse response,
                          LocalDateTime rangeStart,
                          LocalDateTime rangeEndExclusive,
                          Date rangeStartDate,
                          Date rangeEndDate) {
        try {
            long inbound = countSessions(rangeStart, rangeEndExclusive, true);
            long outbound = countSessions(rangeStart, rangeEndExclusive, false);
            long answered = nz(callSessionMapper.selectCount(new LambdaQueryWrapper<CallSession>()
                .ge(CallSession::getStartedAt, rangeStart)
                .lt(CallSession::getStartedAt, rangeEndExclusive)
                .isNotNull(CallSession::getAnsweredAt)));
            long agentAnswer = nz(callSessionMapper.selectCount(new LambdaQueryWrapper<CallSession>()
                .ge(CallSession::getStartedAt, rangeStart)
                .lt(CallSession::getStartedAt, rangeEndExclusive)
                .isNotNull(CallSession::getAnsweredAt)
                .isNotNull(CallSession::getAgentId)
                .and(w -> w.eq(CallSession::getDirection, "INBOUND")
                    .or()
                    .isNull(CallSession::getDirection)
                    .or()
                    .eq(CallSession::getDirection, ""))));
            response.setInboundCount(inbound);
            response.setOutboundCount(outbound);
            response.setAnsweredCount(answered);
            response.setAnswerRate(inbound <= 0 ? 0 : (int) Math.round(answeredInbound(rangeStart, rangeEndExclusive) * 100.0 / inbound));
            response.setAgentAnswerCount(agentAnswer);
            response.setAutoCallbackCount(countAutoCallbacks(rangeStart, rangeEndExclusive, rangeStartDate, rangeEndDate));
        } catch (Exception ignored) {
            // keep zeros
        }
    }

    /** 自动回访：工单回访名单在时段内完成或新建 */
    private long countAutoCallbacks(LocalDateTime rangeStart, LocalDateTime rangeEndExclusive,
                                    Date rangeStartDate, Date rangeEndDate) {
        return nz(outboundMemberMapper.selectCount(new LambdaQueryWrapper<OutboundMember>()
            .eq(OutboundMember::getSourceType, TicketCallbackService.SOURCE)
            .and(w -> w
                .and(a -> a.ge(OutboundMember::getCompletedAt, rangeStart)
                    .lt(OutboundMember::getCompletedAt, rangeEndExclusive))
                .or(b -> b.ge(OutboundMember::getCreateTime, rangeStartDate)
                    .lt(OutboundMember::getCreateTime, rangeEndDate)))));
    }

    private long answeredInbound(LocalDateTime rangeStart, LocalDateTime rangeEndExclusive) {
        return nz(callSessionMapper.selectCount(new LambdaQueryWrapper<CallSession>()
            .ge(CallSession::getStartedAt, rangeStart)
            .lt(CallSession::getStartedAt, rangeEndExclusive)
            .isNotNull(CallSession::getAnsweredAt)
            .and(w -> w.eq(CallSession::getDirection, "INBOUND")
                .or()
                .isNull(CallSession::getDirection)
                .or()
                .eq(CallSession::getDirection, ""))));
    }

    private long countSessions(LocalDateTime rangeStart, LocalDateTime rangeEndExclusive, boolean inbound) {
        LambdaQueryWrapper<CallSession> wrapper = new LambdaQueryWrapper<CallSession>()
            .ge(CallSession::getStartedAt, rangeStart)
            .lt(CallSession::getStartedAt, rangeEndExclusive);
        if (inbound) {
            wrapper.and(w -> w.eq(CallSession::getDirection, "INBOUND")
                .or()
                .isNull(CallSession::getDirection)
                .or()
                .eq(CallSession::getDirection, ""));
        } else {
            wrapper.eq(CallSession::getDirection, "OUTBOUND");
        }
        return nz(callSessionMapper.selectCount(wrapper));
    }

    private void fillOutboundTasks(HomeBusinessOverviewResponse response) {
        long total = 0L;
        long completed = 0L;
        try {
            for (OutboundTaskResponse task : outboundTaskService.list()) {
                total += task.getTotalCount();
                completed += task.getCompletedCount();
            }
        } catch (Exception ignored) {
            // ignore
        }
        try {
            for (AutoOutboundTaskResponse task : autoOutboundTaskService.list()) {
                total += task.getTotalCount();
                completed += task.getCompletedCount();
            }
        } catch (Exception ignored) {
            // ignore
        }
        response.setOutboundTaskTotal(total);
        response.setOutboundTaskCompleted(completed);
        response.setOutboundCompletionRate(total <= 0 ? 0 : (int) Math.round(completed * 100.0 / total));
    }

    private void fillVoicemail(HomeBusinessOverviewResponse response) {
        try {
            response.setVoicemailPending(nz(voiceMailMessageMapper.selectCount(new LambdaQueryWrapper<VoiceMailMessage>()
                .eq(VoiceMailMessage::getStatus, "UNHANDLED"))));
        } catch (Exception ignored) {
            response.setVoicemailPending(0L);
        }
    }

    private long countTicket(TicketStatus status) {
        return nz(ticketMapper.selectCount(new LambdaQueryWrapper<Ticket>()
            .eq(Ticket::getTicketStatus, status)));
    }

    private Set<Long> loadAssignedCustomerIds() {
        List<CustomerAssignment> rows = customerAssignmentMapper.selectList(new LambdaQueryWrapper<CustomerAssignment>()
            .eq(CustomerAssignment::getEnabled, true)
            .select(CustomerAssignment::getCustomerId));
        Set<Long> ids = new HashSet<>();
        for (CustomerAssignment row : rows) {
            if (row.getCustomerId() != null) {
                ids.add(row.getCustomerId());
            }
        }
        return ids;
    }

    private LocalDate parseDate(String raw, LocalDate fallback) {
        if (StringUtils.isBlank(raw)) {
            return fallback;
        }
        try {
            return LocalDate.parse(raw.trim());
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private long nz(Long value) {
        return value == null ? 0L : value;
    }
}
