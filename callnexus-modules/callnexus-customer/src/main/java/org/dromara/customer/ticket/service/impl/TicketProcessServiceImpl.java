package org.dromara.customer.ticket.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.customer.ticket.domain.Ticket;
import org.dromara.customer.ticket.domain.TicketProcessEvent;
import org.dromara.customer.ticket.domain.TicketStatus;
import org.dromara.customer.ticket.domain.request.TicketInternalNodeRequest;
import org.dromara.customer.ticket.domain.request.TicketProcessActionRequest;
import org.dromara.customer.ticket.domain.response.TicketProcessEventResponse;
import org.dromara.customer.ticket.domain.response.TicketResponse;
import org.dromara.customer.ticket.event.TicketAiVisitArmRequested;
import org.dromara.customer.ticket.event.TicketSampleRequested;
import org.dromara.customer.ticket.event.TicketInternalNoticeEvent;
import org.dromara.customer.ticket.mapper.TicketMapper;
import org.dromara.customer.ticket.mapper.TicketProcessEventMapper;
import org.dromara.customer.ticket.service.TicketApplicationService;
import org.dromara.customer.ticket.service.TicketClaimService;
import org.dromara.customer.ticket.service.TicketProcessService;
import org.dromara.customer.form.domain.FormBusinessType;
import org.dromara.customer.form.service.DynamicFormSubmissionService;
import org.dromara.customer.ticket.service.TicketUrgencyLevelService;
import org.dromara.customer.ticket.support.InternalTicketDeptSupport;
import org.dromara.customer.ticket.support.InternalTicketStageSupport;
import org.dromara.customer.ticket.support.TicketHandlePaths;
import org.dromara.customer.water.domain.WaterTicketDispatch;
import org.dromara.customer.water.domain.WaterTicketSecondaryOp;
import org.dromara.customer.water.domain.dto.WaterDtos;
import org.dromara.customer.water.domain.dto.WaterVisitPolicyDtos;
import org.dromara.customer.water.mapper.WaterTicketDispatchMapper;
import org.dromara.customer.water.mapper.WaterTicketSecondaryOpMapper;
import org.dromara.customer.water.service.WaterIntegrationService;
import org.dromara.customer.water.service.WaterVisitPolicyService;
import org.dromara.customer.water.support.WaterVisitSupport;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class TicketProcessServiceImpl implements TicketProcessService {
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final TicketMapper ticketMapper;
    private final TicketProcessEventMapper eventMapper;
    private final WaterTicketDispatchMapper dispatchMapper;
    private final WaterTicketSecondaryOpMapper secondaryOpMapper;
    private final WaterIntegrationService waterIntegrationService;
    private final WaterVisitPolicyService waterVisitPolicyService;
    private final TicketApplicationService ticketApplicationService;
    private final TicketClaimService ticketClaimService;
    private final TicketUrgencyLevelService ticketUrgencyLevelService;
    private final DynamicFormSubmissionService formSubmissionService;
    private final ApplicationEventPublisher eventPublisher;
    private final JdbcTemplate jdbcTemplate;
    private final InternalTicketStageSupport stageSupport;
    private final InternalTicketDeptSupport deptSupport;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TicketResponse applyAction(Long ticketId, TicketProcessActionRequest request) {
        if (request == null || !StringUtils.hasText(request.getAction())) {
            throw new ServiceException("缺少操作类型");
        }
        Ticket ticket = requireTicket(ticketId);
        String action = request.getAction().trim().toUpperCase(Locale.ROOT);
        if (isInternalAgentAction(ticket, action)) {
            assertInternalCreateDepartment(ticket, "仅坐席部门可" + internalAgentActionName(action));
            ticketClaimService.assertInternalAgentWritable(ticket);
        } else {
            ticketClaimService.assertWritable(ticket);
        }
        return switch (action) {
            case "URGE" -> urge(ticket, request);
            case "RESEND" -> resend(ticket, request);
            case "TERMINATE" -> terminate(ticket, request);
            case "REDISPATCH" -> redispatch(ticket, request);
            case "FOLLOW" -> follow(ticket, request);
            case "AUDIT" -> audit(ticket, request);
            case "RETURN" -> returnSource(ticket, request);
            case "MEDIA_CHECK" -> mediaCheck(ticket, request);
            case "VISIT" -> visitMode(ticket, request);
            case "SATISFACTION" -> satisfaction(ticket, request);
            case "EDIT" -> editContent(ticket, request);
            default -> throw new ServiceException("不支持的操作: " + action);
        };
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TicketResponse advanceInternalNode(Long ticketId, TicketInternalNodeRequest request) {
        if (request == null || !StringUtils.hasText(request.getAction())) {
            throw new ServiceException("缺少操作类型");
        }
        Ticket ticket = requireTicket(ticketId);
        String action = request.getAction().trim().toUpperCase(Locale.ROOT);
        if ("ACCEPT".equals(action)) {
            action = "SIGN";
        }
        if (!TicketHandlePaths.INTERNAL_ACTIONS.contains(action)) {
            throw new ServiceException("不支持的内部节点操作: " + action);
        }
        // Dept check before claim, so wrong-dept auto-claim does not mask the real error
        assertInternalNodeActor(ticket, action);
        if ("CLOSE".equals(action)) {
            ticketClaimService.assertInternalAgentWritable(ticket);
        } else if ("FOLLOW".equals(action) && deptSupport.matchesCreateDepartment(ticket)
            && !deptSupport.matchesAssignDepartment(ticket) && !LoginHelper.isSuperAdmin()) {
            ticketClaimService.assertInternalAgentWritable(ticket);
        } else {
            ticketClaimService.assertWritable(ticket);
        }
        String current = TicketHandlePaths.normalizeInternalNode(
            blankTo(ticket.getCurrentNodeName(), TicketHandlePaths.NODE_PENDING_SIGN));
        String next;
        String title;
        Map<String, Object> extra = new java.util.HashMap<>();
        extra.put("action", action);
        extra.put("fromNode", current);
        switch (action) {
            case "SIGN" -> {
                if (!TicketHandlePaths.NODE_PENDING_SIGN.equals(current)) {
                    throw new ServiceException("当前节点「" + current + "」不可签收");
                }
                next = TicketHandlePaths.NODE_SIGNED;
                title = "签收";
                ticket.setTicketStatus(TicketStatus.PROCESSING);
                ticket.setSignPerson(operatorDisplayName());
                ticket.setSignPhone(stageSupport.operatorPhone());
                ticket.setSignTime(new Date());
            }
            case "DISPATCH" -> {
                if (!TicketHandlePaths.NODE_SIGNED.equals(current)
                    && !TicketHandlePaths.NODE_DISPATCHED.equals(current)) {
                    throw new ServiceException("当前节点「" + current + "」不可派工");
                }
                if (request.getHandlerUserId() == null && !StringUtils.hasText(request.getHandlerUserName())) {
                    throw new ServiceException("请指定责任人");
                }
                String handlerName = StringUtils.hasText(request.getHandlerUserName())
                    ? request.getHandlerUserName().trim()
                    : String.valueOf(request.getHandlerUserId());
                if (request.getHandlerUserId() != null) {
                    ticket.setInternalHandlerId(request.getHandlerUserId());
                    if (!StringUtils.hasText(request.getResponsiblePhone())) {
                        ticket.setResponsiblePhone(stageSupport.phoneOf(request.getHandlerUserId()));
                    }
                }
                ticket.setInternalHandlerName(handlerName);
                Date assignAt = new Date();
                ticket.setAssignTime(assignAt);
                if (StringUtils.hasText(request.getResponsiblePhone())) {
                    ticket.setResponsiblePhone(request.getResponsiblePhone().trim());
                }
                if (!StringUtils.hasText(ticket.getResponsiblePhone())) {
                    throw new ServiceException("请填写责任人联系电话");
                }
                if (Boolean.TRUE.equals(request.getSkipArrival())) {
                    ticket.setSkipArrival(true);
                    ticket.setExpectedArrivalAt(null);
                    ticket.setExpectedArrivalSystemAt(null);
                    ticket.setArrivalOnTime("无需进场");
                } else {
                    ticket.setSkipArrival(false);
                    // 派工后 1 小时内进场，超时记未及时
                    Date expectedAt = Date.from(assignAt.toInstant().plusSeconds(3600));
                    ticket.setExpectedArrivalAt(expectedAt);
                    ticket.setExpectedArrivalSystemAt(assignAt);
                    ticket.setArrivalOnTime(null);
                }
                next = TicketHandlePaths.NODE_DISPATCHED;
                title = "派工";
                extra.put("handlerUserId", request.getHandlerUserId());
                extra.put("handlerUserName", handlerName);
                extra.put("responsiblePhone", ticket.getResponsiblePhone());
                extra.put("skipArrival", Boolean.TRUE.equals(ticket.getSkipArrival()));
            }
            case "ARRIVE" -> {
                if (!TicketHandlePaths.NODE_DISPATCHED.equals(current)
                    && !TicketHandlePaths.NODE_ARRIVED.equals(current)) {
                    throw new ServiceException("当前节点「" + current + "」不可登记进场");
                }
                ticket.setArrivePerson(operatorDisplayName());
                ticket.setArrivePhone(stageSupport.operatorPhone());
                if (Boolean.TRUE.equals(request.getSkipArrival())) {
                    ticket.setSkipArrival(true);
                    ticket.setArrivalNote(StringUtils.hasText(request.getArrivalNote())
                        ? request.getArrivalNote().trim()
                        : (StringUtils.hasText(request.getContent()) ? request.getContent().trim() : "无需进场"));
                    ticket.setArrivalOnTime("无需进场");
                    next = TicketHandlePaths.NODE_ARRIVED;
                    title = "无需进场";
                    extra.put("skipArrival", true);
                } else {
                    Date arrivalAt = parseInternalDateTime(request.getArrivalAt());
                    if (arrivalAt == null) {
                        throw new ServiceException("请填写实际进场时间");
                    }
                    String arrivalAttachments = request.getArrivalAttachments() == null
                        ? "" : request.getArrivalAttachments().trim();
                    if (!InternalTicketStageSupport.hasAttachments(arrivalAttachments)) {
                        throw new ServiceException("请上传抵达目的地照片");
                    }
                    String arrivalNote = StringUtils.hasText(request.getArrivalNote())
                        ? request.getArrivalNote().trim()
                        : (StringUtils.hasText(request.getContent()) ? request.getContent().trim() : "");
                    ticket.setSkipArrival(false);
                    ticket.setArrivalAt(arrivalAt);
                    ticket.setActualArrivalSystemAt(new Date());
                    ticket.setArrivalAttachments(arrivalAttachments);
                    if (StringUtils.hasText(arrivalNote)) {
                        ticket.setArrivalNote(arrivalNote);
                    }
                    ticket.setArrivalOnTime(inferArrivalOnTime(ticket));
                    next = TicketHandlePaths.NODE_ARRIVED;
                    title = "进场";
                    extra.put("arrivalAt", request.getArrivalAt());
                    extra.put("arrivalOnTime", ticket.getArrivalOnTime());
                    extra.put("attachments", ticket.getArrivalAttachments());
                    extra.put("hasAttachments", true);
                }
            }
            case "PROCESS" -> {
                if (!TicketHandlePaths.NODE_ARRIVED.equals(current)
                    && !TicketHandlePaths.NODE_PROCESSING.equals(current)) {
                    throw new ServiceException("当前节点「" + current + "」不可登记处理");
                }
                if (StringUtils.hasText(request.getHandleMeasure())) {
                    ticket.setHandleMeasure(request.getHandleMeasure().trim());
                }
                String result = StringUtils.hasText(request.getHandleResult())
                    ? request.getHandleResult().trim()
                    : (StringUtils.hasText(request.getContent()) ? request.getContent().trim() : "");
                if (!StringUtils.hasText(result) && !StringUtils.hasText(ticket.getHandleMeasure())) {
                    throw new ServiceException("请填写处理措施或处理情况");
                }
                String processAttachments = request.getHandleAttachments() == null
                    ? blankTo(ticket.getHandleAttachments(), "")
                    : request.getHandleAttachments().trim();
                if (!Boolean.TRUE.equals(ticket.getSkipArrival())
                    && !InternalTicketStageSupport.hasAttachments(processAttachments)) {
                    throw new ServiceException("请上传处理中工作照片");
                }
                if (StringUtils.hasText(result)) {
                    ticket.setHandleResult(result);
                }
                ticket.setHandleAttachments(processAttachments);
                if (ticket.getProcessAt() == null) {
                    ticket.setProcessAt(new Date());
                }
                ticket.setProcessPerson(operatorDisplayName());
                ticket.setProcessPhone(stageSupport.operatorPhone());
                next = TicketHandlePaths.NODE_PROCESSING;
                title = "处理中";
                if (StringUtils.hasText(ticket.getHandleAttachments())) {
                    extra.put("attachments", ticket.getHandleAttachments().trim());
                    extra.put("hasAttachments", true);
                }
            }
            case "COMPLETE" -> {
                if (!TicketHandlePaths.NODE_PROCESSING.equals(current)
                    && !TicketHandlePaths.NODE_COMPLETED.equals(current)) {
                    throw new ServiceException("当前节点「" + current + "」不可登记处理完毕");
                }
                String completeAttachments = request.getCompleteAttachments() == null
                    ? blankTo(ticket.getCompleteAttachments(), "")
                    : request.getCompleteAttachments().trim();
                if (!Boolean.TRUE.equals(ticket.getSkipArrival())
                    && !InternalTicketStageSupport.hasAttachments(completeAttachments)) {
                    throw new ServiceException("请上传处理完毕照片");
                }
                String completeNote = StringUtils.hasText(request.getCompleteNote())
                    ? request.getCompleteNote().trim()
                    : (StringUtils.hasText(request.getContent()) ? request.getContent().trim() : "");
                ticket.setCompleteAttachments(completeAttachments);
                if (StringUtils.hasText(completeNote)) {
                    ticket.setCompleteNote(completeNote);
                }
                if (ticket.getCompleteAt() == null) {
                    ticket.setCompleteAt(new Date());
                }
                ticket.setCompletePerson(operatorDisplayName());
                ticket.setCompletePhone(stageSupport.operatorPhone());
                next = TicketHandlePaths.NODE_COMPLETED;
                title = "处理完毕";
                if (StringUtils.hasText(ticket.getCompleteAttachments())) {
                    extra.put("attachments", ticket.getCompleteAttachments().trim());
                    extra.put("hasAttachments", true);
                }
            }
            case "REPORT" -> {
                if (!TicketHandlePaths.NODE_COMPLETED.equals(current)
                    && !TicketHandlePaths.NODE_REPORTED.equals(current)) {
                    throw new ServiceException("请先完成「处理完毕」后再上报");
                }
                String summary = StringUtils.hasText(request.getReportSummary())
                    ? request.getReportSummary().trim()
                    : (StringUtils.hasText(request.getContent()) ? request.getContent().trim()
                        : blankTo(ticket.getReportSummary(), ""));
                if (!StringUtils.hasText(summary)) {
                    throw new ServiceException("请填写本次工单处理总结");
                }
                String cause = StringUtils.hasText(request.getEventCause())
                    ? request.getEventCause().trim() : blankTo(ticket.getEventCause(), summary);
                String measure = StringUtils.hasText(request.getHandleMeasure())
                    ? request.getHandleMeasure().trim() : blankTo(ticket.getHandleMeasure(), summary);
                ticket.setReportSummary(summary);
                ticket.setEventCause(cause);
                ticket.setHandleMeasure(measure);
                ticket.setHandleResult(summary);
                ticket.setReportTime(new Date());
                ticket.setReporterName(operatorDisplayName());
                ticket.setReportPhone(stageSupport.operatorPhone());
                next = TicketHandlePaths.NODE_REPORTED;
                title = "上报";
                extra.put("reportSummary", summary);
            }
            case "FOLLOW" -> {
                String followContent = StringUtils.hasText(request.getContent())
                    ? request.getContent().trim() : "";
                if (!StringUtils.hasText(followContent)) {
                    throw new ServiceException("请填写跟进内容");
                }
                String followAttach = StringUtils.hasText(request.getFollowAttachments())
                    ? request.getFollowAttachments().trim()
                    : (StringUtils.hasText(request.getHandleAttachments())
                        ? request.getHandleAttachments().trim() : "");
                String deptName = blankTo(ticket.getAssignDeptName(), "");
                try {
                    var user = LoginHelper.getLoginUser();
                    if (user != null && StringUtils.hasText(user.getDeptName())) {
                        deptName = user.getDeptName().trim();
                    }
                } catch (Exception ignored) {
                    // keep assign dept
                }
                next = current;
                title = "跟进";
                extra.put("attachments", followAttach);
                extra.put("deptName", deptName);
                ticketMapper.updateById(ticket);
                appendEvent(ticket, "INTERNAL_FOLLOW", title, followContent, extra);
                return ticketApplicationService.get(ticket.getId());
            }
            case "CLOSE" -> {
                if (!TicketHandlePaths.NODE_REPORTED.equals(current)) {
                    throw new ServiceException("请先上报处理总结后再办结");
                }
                if (!StringUtils.hasText(ticket.getReportSummary())
                    && !StringUtils.hasText(ticket.getHandleResult())) {
                    throw new ServiceException("请先上报本次工单处理总结后再办结");
                }
                extra.put("closeBy", "AGENT_DEPT");
                assertInternalVisitBeforeClose(ticket);
                if (Boolean.TRUE.equals(request.getSkipArrival())) {
                    ticket.setSkipArrival(true);
                }
                boolean skipArrival = Boolean.TRUE.equals(ticket.getSkipArrival());
                if (!skipArrival && ticket.getArrivalAt() == null) {
                    throw new ServiceException("请先登记进场信息后再办结（或勾选无需进场）");
                }
                applyInternalCloseFields(ticket, request, skipArrival);
                next = TicketHandlePaths.NODE_CLOSED;
                title = "办结";
                ticket.setTicketStatus(TicketStatus.RESOLVED);
                ticket.setResolvedAt(new Date());
                ticket.setClosedAt(new Date());
                ticket.setCloserName(operatorDisplayName());
                ticket.setCloserPhone(stageSupport.operatorPhone());
            }
            default -> throw new ServiceException("不支持的内部节点操作: " + action);
        }
        ticket.setCurrentNodeCode(action);
        ticket.setCurrentNodeName(next);
        extra.put("toNode", next);
        ticketMapper.updateById(ticket);
        String content = StringUtils.hasText(request.getContent())
            ? request.getContent().trim()
            : title + "：" + current + " → " + next;
        if ("DISPATCH".equals(action) && ticket.getInternalHandlerName() != null) {
            content = title + "给「" + ticket.getInternalHandlerName() + "」：" + current + " → " + next;
        }
        if ("ARRIVE".equals(action) && StringUtils.hasText(ticket.getArrivalNote())) {
            content = ticket.getArrivalNote();
        }
        if ("PROCESS".equals(action) && StringUtils.hasText(ticket.getHandleResult())) {
            content = ticket.getHandleResult();
        }
        if ("COMPLETE".equals(action) && StringUtils.hasText(ticket.getCompleteNote())) {
            content = ticket.getCompleteNote();
        }
        if ("REPORT".equals(action) && StringUtils.hasText(ticket.getReportSummary())) {
            content = ticket.getReportSummary();
        }
        if ("CLOSE".equals(action)) {
            eventPublisher.publishEvent(new TicketSampleRequested(ticket.getTenantId(), ticket.getId()));
            content = buildInternalCloseContent(ticket);
            extra.put("arrivalOnTime", blankTo(ticket.getArrivalOnTime(), ""));
            extra.put("overtime", blankTo(ticket.getOvertimeFlag(), ""));
            extra.put("qualified", blankTo(ticket.getQualifiedFlag(), ""));
            extra.put("satisfaction", blankTo(ticket.getCloseSatisfaction(), ""));
            extra.put("responsibility", blankTo(ticket.getCloseResponsibility(), ""));
            extra.put("skipArrival", Boolean.TRUE.equals(ticket.getSkipArrival()));
        }
        appendEvent(ticket, "INTERNAL_NODE", title, content, extra);
        if ("DISPATCH".equals(action) && ticket.getInternalHandlerId() != null) {
            eventPublisher.publishEvent(new TicketInternalNoticeEvent(
                TicketInternalNoticeEvent.ASSIGN_HANDLER,
                ticket.getId(),
                ticket.getTicketNo(),
                ticket.getAssignDeptCode(),
                ticket.getAssignDeptName(),
                ticket.getInternalHandlerId(),
                ticket.getInternalHandlerName(),
                safeOperatorId()
            ));
        }
        // 上报/处理中/办结到达策略触发节点后，按同一套回访条件分流人工/智能体
        if ("REPORT".equals(action) || "PROCESS".equals(action) || "COMPLETE".equals(action) || "CLOSE".equals(action)) {
            maybeApplyInternalVisitPolicy(ticket);
        }
        return ticketApplicationService.get(ticket.getId());
    }

    /**
     * 内部正式单：与二级共用「触发节点 + 判定字段 + 条件」策略，自动分流人工/智能体回访。
     */
    private void maybeApplyInternalVisitPolicy(Ticket ticket) {
        if (!TicketHandlePaths.isInternal(ticket.getHandlePath()) || !WaterVisitSupport.isFormalTicket(ticket)) {
            return;
        }
        if (!WaterVisitSupport.isVisitUnset(ticket.getVisitMode())) {
            return;
        }
        String status = blankTo(ticket.getCurrentNodeName(), "");
        if (!waterVisitPolicyService.isVisitTriggerReady(status)) {
            return;
        }
        if (!waterVisitPolicyService.hasJudgeFieldValue(ticket)) {
            return;
        }
        WaterVisitPolicyDtos.DecisionView decision = waterVisitPolicyService.decide(
            ticket, waterVisitPolicyService.asJudgeDispatch(ticket));
        if (decision == null) {
            return;
        }
        String visitMode = WaterVisitSupport.normalizeChannel(decision.getChannel());
        ticket.setVisitMode(visitMode);
        ticket.setVisitStatus(TicketApplicationServiceImpl.visitStatusFromMode(visitMode));
        ticketMapper.updateById(ticket);
        String reason = blankTo(decision.getReason(), "");
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("visitMode", visitMode);
        extra.put("auto", true);
        extra.put("reason", reason);
        extra.put("dispatchStatus", status);
        extra.put("scope", "INTERNAL");
        appendEvent(ticket, "VISIT", "回访分流（策略自动）",
            "内部节点「" + status + "」触发建议：" + WaterVisitSupport.modeLabel(visitMode),
            extra);
        if ("AI".equalsIgnoreCase(visitMode)) {
            eventPublisher.publishEvent(new TicketAiVisitArmRequested(TenantHelper.getTenantId(), ticket.getId()));
        }
    }

    private void applyInternalCloseFields(Ticket ticket, TicketInternalNodeRequest request, boolean skipArrival) {
        if (request.getWorkHours() != null) {
            ticket.setWorkHours(request.getWorkHours());
        }
        if (StringUtils.hasText(request.getSatisfaction())) {
            ticket.setCloseSatisfaction(request.getSatisfaction().trim());
        } else if (!StringUtils.hasText(ticket.getCloseSatisfaction())) {
            ticket.setCloseSatisfaction("未评价");
        }
        if (StringUtils.hasText(request.getResponsibility())) {
            ticket.setCloseResponsibility(request.getResponsibility().trim());
        } else if (!StringUtils.hasText(ticket.getCloseResponsibility())) {
            ticket.setCloseResponsibility("我方");
        }
        if (request.getUserOpinion() != null) {
            ticket.setCloseUserOpinion(request.getUserOpinion().trim());
        }
        if (request.getRemark() != null) {
            ticket.setCloseRemark(request.getRemark().trim());
        }
        if (StringUtils.hasText(request.getQualified())) {
            ticket.setQualifiedFlag(request.getQualified().trim());
        } else if (!StringUtils.hasText(ticket.getQualifiedFlag())) {
            ticket.setQualifiedFlag("合格");
        }
        if (StringUtils.hasText(request.getResent())) {
            ticket.setResentFlag(request.getResent().trim());
        } else if (!StringUtils.hasText(ticket.getResentFlag())) {
            ticket.setResentFlag("否");
        }
        if (StringUtils.hasText(request.getTerminated())) {
            ticket.setTerminatedFlag(request.getTerminated().trim());
        } else if (!StringUtils.hasText(ticket.getTerminatedFlag())) {
            ticket.setTerminatedFlag("否");
        }
        if (StringUtils.hasText(request.getUrged())) {
            ticket.setUrgedFlag(request.getUrged().trim());
        } else if (!StringUtils.hasText(ticket.getUrgedFlag())) {
            ticket.setUrgedFlag("否");
        }
        if (StringUtils.hasText(request.getMisjudged())) {
            ticket.setMisjudgedFlag(request.getMisjudged().trim());
        } else if (!StringUtils.hasText(ticket.getMisjudgedFlag())) {
            ticket.setMisjudgedFlag("没有误判");
        }

        String arrivalOnTime;
        if (skipArrival) {
            arrivalOnTime = "无需进场";
        } else if (StringUtils.hasText(ticket.getArrivalOnTime())
            && !"无需进场".equals(ticket.getArrivalOnTime())) {
            arrivalOnTime = ticket.getArrivalOnTime();
        } else {
            arrivalOnTime = inferArrivalOnTime(ticket);
        }
        ticket.setArrivalOnTime(arrivalOnTime);

        ticket.setOvertimeFlag(inferOvertime(ticket));
    }

    private String inferArrivalOnTime(Ticket ticket) {
        return stageSupport.inferArrivalOnTime(ticket);
    }

    private String inferOvertime(Ticket ticket) {
        if (Boolean.TRUE.equals(ticket.getSkipArrival())) {
            return "未超时";
        }
        Date start = ticket.getDispatchAt() != null ? ticket.getDispatchAt() : ticket.getCreateTime();
        Date arrival = ticket.getArrivalAt();
        if (start == null || arrival == null) {
            return "未超时";
        }
        long minutes = Math.max(0L, (arrival.getTime() - start.getTime()) / 60000L);
        return minutes > 60 ? "超时" : "未超时";
    }

    private String buildInternalCloseContent(Ticket ticket) {
        StringBuilder sb = new StringBuilder("办结");
        if (ticket.getWorkHours() != null) {
            sb.append("；工时").append(ticket.getWorkHours()).append("小时");
        }
        sb.append("；进场").append(blankTo(ticket.getArrivalOnTime(), "-"));
        sb.append("；超时").append(blankTo(ticket.getOvertimeFlag(), "-"));
        sb.append("；合格").append(blankTo(ticket.getQualifiedFlag(), "-"));
        sb.append("；满意").append(blankTo(ticket.getCloseSatisfaction(), "-"));
        sb.append("；责任方").append(blankTo(ticket.getCloseResponsibility(), "-"));
        if (StringUtils.hasText(ticket.getCloseUserOpinion())) {
            sb.append("；反馈：").append(ticket.getCloseUserOpinion().trim());
        }
        return sb.toString();
    }

    /** 内部正式单：与二级共用「办结前回访」策略 */
    private void assertInternalVisitBeforeClose(Ticket ticket) {
        if (!WaterVisitSupport.isFormalTicket(ticket) || !waterVisitPolicyService.requireVisitBeforeClose()) {
            return;
        }
        String mode = ticket.getVisitMode() == null ? "" : ticket.getVisitMode().trim().toUpperCase(Locale.ROOT);
        if (!StringUtils.hasText(mode) || "NONE".equals(mode)) {
            throw new ServiceException("当前策略要求正式单先完成回访分流（人工/智能），再办结");
        }
        String status = TicketApplicationServiceImpl.resolveVisitStatus(
            ticket.getVisitMode(), ticket.getVisitStatus(), ticket.getAiSatisfaction());
        if (!"DONE".equalsIgnoreCase(blankTo(status, ""))) {
            if ("AI".equals(mode)) {
                throw new ServiceException("当前策略要求正式单智能体回访完成后再办结");
            }
            throw new ServiceException("当前策略要求正式单人工回访先登记结果，再办结");
        }
    }

    private Date parseInternalDateTime(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String text = raw.trim().replace('T', ' ');
        if (text.length() == 10) {
            text = text + " 00:00:00";
        }
        try {
            LocalDateTime ldt = LocalDateTime.parse(text, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
            return Date.from(ldt.atZone(ZoneId.systemDefault()).toInstant());
        } catch (Exception ignored) {
            // try shorter formatter
        }
        try {
            LocalDateTime ldt = LocalDateTime.parse(text, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
            return Date.from(ldt.atZone(ZoneId.systemDefault()).toInstant());
        } catch (Exception ex) {
            throw new ServiceException("进场日期格式无效，请使用 yyyy-MM-dd HH:mm");
        }
    }

    private void assertInternalTicketOperable(Ticket ticket) {
        assertInternalTicketActive(ticket);
        if (LoginHelper.isSuperAdmin()) {
            return;
        }
        if (!deptSupport.matchesAssignDepartment(ticket)) {
            throw new ServiceException("仅转办部门人员可办理内部工单中间环节");
        }
    }

    private void assertInternalTicketActive(Ticket ticket) {
        if (!TicketHandlePaths.isInternal(ticket.getHandlePath())
            || TicketHandlePaths.isPipeNetworkDept(ticket.getAssignDeptName())) {
            throw new ServiceException("仅内部工单支持节点推进；管网管理部请走二级推送");
        }
        if (ticket.getTicketStatus() == TicketStatus.CLOSED) {
            throw new ServiceException("工单已关闭");
        }
        if ("终止".equals(blankTo(ticket.getCurrentNodeName(), ""))
            || "是".equals(blankTo(ticket.getTerminatedFlag(), ""))) {
            throw new ServiceException("工单已终止");
        }
        if (TicketHandlePaths.NODE_CLOSED.equals(blankTo(ticket.getCurrentNodeName(), ""))) {
            throw new ServiceException("工单已办结");
        }
    }

    private void assertInternalNodeActor(Ticket ticket, String action) {
        assertInternalTicketActive(ticket);
        if (LoginHelper.isSuperAdmin()) {
            return;
        }
        if ("CLOSE".equals(action)) {
            assertInternalCreateDepartment(ticket, "仅坐席部门可办结");
            return;
        }
        if ("FOLLOW".equals(action)) {
            if (deptSupport.matchesAssignDepartment(ticket) || deptSupport.matchesCreateDepartment(ticket)) {
                return;
            }
            throw new ServiceException("仅坐席部门或转办部门可跟进内部工单");
        }
        if (!deptSupport.matchesAssignDepartment(ticket)) {
            throw new ServiceException("仅转办部门人员可办理签收、派工、进场、处理和上报");
        }
    }

    private void assertInternalCreateDepartment(Ticket ticket, String message) {
        if (!deptSupport.isInternalOperableTicket(ticket)) {
            return;
        }
        if (LoginHelper.isSuperAdmin()) {
            return;
        }
        if (!deptSupport.matchesCreateDepartment(ticket)) {
            throw new ServiceException(message);
        }
    }

    private boolean isInternalAgentAction(Ticket ticket, String action) {
        if (!deptSupport.isInternalOperableTicket(ticket)) {
            return false;
        }
        return "URGE".equals(action) || "RESEND".equals(action) || "TERMINATE".equals(action)
            || "REDISPATCH".equals(action) || "EDIT".equals(action)
            || "VISIT".equals(action) || "SATISFACTION".equals(action);
    }

    private static String internalAgentActionName(String action) {
        return switch (action) {
            case "URGE" -> "催办";
            case "RESEND" -> "重发";
            case "TERMINATE" -> "终止";
            case "REDISPATCH" -> "重新派发";
            case "EDIT" -> "修改受理信息";
            case "VISIT" -> "回访分流";
            case "SATISFACTION" -> "登记满意度";
            default -> "操作";
        };
    }

    /**
     * 转办部门校验：会话 deptId / token extra 可能不准（雪花精度或会话过期未刷新），
     * 以 sys_user.dept_id 为准，并兜底按部门名称比对。
     */
    private boolean matchesAssignDepartment(Ticket ticket) {
        String assignCode = blankTo(ticket.getAssignDeptCode(), "").trim();
        String assignName = normalizeDeptName(ticket.getAssignDeptName());
        if (!StringUtils.hasText(assignCode) && !StringUtils.hasText(assignName)) {
            return false;
        }

        Long sessionDeptId = null;
        String sessionDeptName = null;
        Long userId = null;
        try {
            var user = LoginHelper.getLoginUser();
            if (user != null) {
                sessionDeptId = user.getDeptId();
                sessionDeptName = user.getDeptName();
                userId = user.getUserId();
            }
        } catch (Exception ignored) {
            // fall through
        }
        if (userId == null) {
            userId = LoginHelper.getUserId();
        }

        if (deptIdMatches(assignCode, sessionDeptId) || deptNameMatches(assignName, sessionDeptName)) {
            return true;
        }
        if (deptIdMatches(assignCode, LoginHelper.getDeptId())
            || deptNameMatches(assignName, LoginHelper.getDeptName())) {
            return true;
        }
        // 回查用户表：本地会话常出现 create_dept/会话 dept=100，而 sys_user.dept_id 才是真实部门
        Long dbDeptId = loadUserDeptId(userId);
        if (deptIdMatches(assignCode, dbDeptId)) {
            return true;
        }
        String dbDeptName = loadUserDeptName(dbDeptId);
        return deptNameMatches(assignName, dbDeptName);
    }

    private boolean deptIdMatches(String assignCode, Long deptId) {
        return StringUtils.hasText(assignCode) && deptId != null
            && assignCode.equals(String.valueOf(deptId));
    }

    private boolean deptNameMatches(String assignName, String deptName) {
        String left = normalizeDeptName(assignName);
        String right = normalizeDeptName(deptName);
        return StringUtils.hasText(left) && left.equals(right);
    }

    private String normalizeDeptName(String name) {
        if (name == null) {
            return "";
        }
        return name.trim().replaceAll("[/\\\\]+\\s*$", "").trim();
    }

    private Long loadUserDeptId(Long userId) {
        if (userId == null || jdbcTemplate == null) {
            return null;
        }
        try {
            List<Long> rows = jdbcTemplate.query(
                "SELECT dept_id FROM sys_user WHERE user_id = ? AND del_flag = '0' LIMIT 1",
                (rs, i) -> rs.getObject(1) == null ? null : rs.getLong(1),
                userId);
            return rows.isEmpty() ? null : rows.get(0);
        } catch (Exception ignored) {
            return null;
        }
    }

    private String loadUserDeptName(Long deptId) {
        if (deptId == null || jdbcTemplate == null) {
            return null;
        }
        try {
            List<String> rows = jdbcTemplate.query(
                "SELECT dept_name FROM sys_dept WHERE dept_id = ? AND del_flag = '0' LIMIT 1",
                (rs, i) -> rs.getString(1),
                deptId);
            return rows.isEmpty() ? null : rows.get(0);
        } catch (Exception ignored) {
            return null;
        }
    }

    @Override
    public List<TicketProcessEventResponse> listEvents(Long ticketId) {
        ticketApplicationService.get(ticketId);
        List<TicketProcessEvent> events = eventMapper.selectList(new LambdaQueryWrapper<TicketProcessEvent>()
            .eq(TicketProcessEvent::getTicketId, ticketId)
            .orderByDesc(TicketProcessEvent::getCreateTime)
            .orderByDesc(TicketProcessEvent::getId));
        return events.stream().map(this::toEventResponse).toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TicketResponse extractOpinion(Long ticketId, String sourceText) {
        Ticket ticket = requireTicket(ticketId);
        ticketClaimService.assertWritable(ticket);
        String text = StringUtils.hasText(sourceText) ? sourceText : firstNonBlank(ticket.getCallReason(), ticket.getAiCustomerOpinion());
        String satisfaction = inferSatisfaction(text);
        String opinion = summarizeOpinion(text);
        ticket.setAiSatisfaction(satisfaction);
        ticket.setAiCustomerOpinion(opinion);
        ticketMapper.updateById(ticket);
        appendEvent(ticket, "SATISFACTION", "智能抽取客户意见",
            "满意度：" + nullToDash(satisfaction) + "；意见：" + nullToDash(opinion),
            Map.of("satisfaction", nullToEmpty(satisfaction), "customerOpinion", nullToEmpty(opinion), "source", "EXTRACT"));
        return ticketApplicationService.get(ticketId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void recordAiCallback(Long ticketId, String visitStatus, String satisfaction, String opinion, String resultLabel) {
        if (ticketId == null) {
            return;
        }
        Ticket ticket = ticketMapper.selectById(ticketId);
        if (ticket == null) {
            return;
        }
        String status = visitStatus == null ? "" : visitStatus.trim().toUpperCase();
        if ("IN_PROGRESS".equals(status)) {
            appendEvent(ticket, "VISIT", "智能体回访拨打中",
                "智能体外呼已开始拨打",
                Map.of("visitMode", "AI", "visitStatus", "IN_PROGRESS", "source", "AI_CALLBACK"));
            return;
        }
        boolean failed = "FAILED".equals(status);
        boolean incomplete = "INCOMPLETE".equals(status);
        String finalStatus = failed ? "FAILED" : incomplete ? "INCOMPLETE" : "DONE";
        String title = failed ? "智能体回访失败" : incomplete ? "智能体回访未完成" : "智能体回访完成";
        String content = "结果：" + nullToDash(firstNonBlank(resultLabel, opinion))
            + "；满意度：" + nullToDash(satisfaction);
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("visitMode", "AI");
        extra.put("visitStatus", finalStatus);
        extra.put("source", "AI_CALLBACK");
        if (StringUtils.hasText(satisfaction)) {
            extra.put("satisfaction", satisfaction.trim());
            ticket.setAiSatisfaction(satisfaction.trim());
        }
        if (StringUtils.hasText(opinion)) {
            extra.put("customerOpinion", opinion.trim());
            ticket.setAiCustomerOpinion(opinion.trim());
        }
        if (StringUtils.hasText(resultLabel)) {
            extra.put("resultLabel", resultLabel.trim());
        }
        // 与过程事件一并落库终态，避免仅写事件而工单仍停在待回访
        ticket.setVisitMode("AI");
        ticket.setVisitStatus(finalStatus);
        LambdaUpdateWrapper<Ticket> statusUpdate = new LambdaUpdateWrapper<Ticket>()
            .eq(Ticket::getId, ticketId)
            .set(Ticket::getVisitMode, "AI")
            .set(Ticket::getVisitStatus, finalStatus);
        if (StringUtils.hasText(satisfaction)) {
            statusUpdate.set(Ticket::getAiSatisfaction, satisfaction.trim());
        }
        if (StringUtils.hasText(opinion)) {
            statusUpdate.set(Ticket::getAiCustomerOpinion, opinion.trim());
        }
        ticketMapper.update(null, statusUpdate);
        appendEvent(ticket, "SATISFACTION", title, content, extra);
        // 字段可能已由外呼模块写入；此处再同步二级办理展示
        if (StringUtils.hasText(ticket.getAiSatisfaction()) || StringUtils.hasText(ticket.getAiCustomerOpinion())) {
            syncDispatchSatisfaction(ticket);
        }
    }

    private TicketResponse urge(Ticket ticket, TicketProcessActionRequest request) {
        assertActive(ticket);
        String content = requireContent(request.getContent(), "请填写催办说明（用户再次来电催进度）");
        if (!TicketHandlePaths.isInternal(ticket.getHandlePath())
            || TicketHandlePaths.isPipeNetworkDept(ticket.getAssignDeptName())) {
            throw new ServiceException("管网二级工单无催办接口，填错请终止后重发");
        }
        if (TicketHandlePaths.isInternal(ticket.getHandlePath())) {
            assertInternalCreateDepartment(ticket, "仅坐席部门可催办");
            assertInternalSecondaryOp(ticket);
            ticket.setUrgedFlag("是");
            ticketMapper.updateById(ticket);
            Map<String, Object> extra = secondaryExtra(request, null, null);
            extra.put("scope", "INTERNAL");
            String urgedDept = firstNonBlank(request.getSuggestedDeptName(), ticket.getAssignDeptName());
            if (StringUtils.hasText(urgedDept)) {
                extra.put("urgedDeptName", urgedDept.trim());
            }
            if (StringUtils.hasText(request.getSuggestedDeptCode())) {
                extra.put("urgedDeptCode", request.getSuggestedDeptCode().trim());
            }
            if (StringUtils.hasText(request.getAttachments())) {
                extra.put("attachments", request.getAttachments().trim());
            }
            appendEvent(ticket, "URGE", "催办", content, extra);
            return ticketApplicationService.get(ticket.getId());
        }
        throw new ServiceException("管网二级工单无催办接口，填错请终止后重发");
    }

    private TicketResponse resend(Ticket ticket, TicketProcessActionRequest request) {
        assertActive(ticket);
        String content = requireContent(request.getContent(), "请填写重发说明（办理不正确，原流程保留，子表补充）");
        if (!TicketHandlePaths.isInternal(ticket.getHandlePath())
            || TicketHandlePaths.isPipeNetworkDept(ticket.getAssignDeptName())) {
            throw new ServiceException("管网二级工单无重发补充接口，请先终止再重发");
        }
        if (TicketHandlePaths.isInternal(ticket.getHandlePath())) {
            assertInternalCreateDepartment(ticket, "仅坐席部门可重发");
            assertInternalSecondaryOp(ticket);
            String prevNode = blankTo(ticket.getCurrentNodeName(), "");
            Map<String, Object> extra = secondaryExtra(request, null, null);
            extra.put("scope", "INTERNAL");
            extra.put("prevNode", prevNode);
            if (StringUtils.hasText(request.getSuggestedDeptName())) {
                extra.put("suggestedDeptName", request.getSuggestedDeptName().trim());
            }
            if (StringUtils.hasText(request.getSuggestedDeptCode())) {
                extra.put("suggestedDeptCode", request.getSuggestedDeptCode().trim());
            }
            // Internal resend: roll back to pending-sign so dept can handle again
            resetInternalToPendingSign(ticket, true);
            applySuggestedAssignDept(ticket, request);
            ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
                .eq(Ticket::getId, ticket.getId())
                .set(Ticket::getResentFlag, "是"));
            ticket.setResentFlag("是");
            appendEvent(ticket, "RESEND", "重发", content, extra);
            if (StringUtils.hasText(ticket.getAssignDeptCode())) {
                eventPublisher.publishEvent(new TicketInternalNoticeEvent(
                    TicketInternalNoticeEvent.ASSIGN_DEPT,
                    ticket.getId(),
                    ticket.getTicketNo(),
                    ticket.getAssignDeptCode(),
                    ticket.getAssignDeptName(),
                    null,
                    null,
                    safeOperatorId()
                ));
            }
            return ticketApplicationService.get(ticket.getId());
        }
        throw new ServiceException("管网二级工单无重发补充接口，请先终止再重发");
    }

    private TicketResponse terminate(Ticket ticket, TicketProcessActionRequest request) {
        if (ticket.getTicketStatus() == TicketStatus.CLOSED) {
            throw new ServiceException("已关闭工单不可终止");
        }
        String content = requireContent(request.getContent(),
            TicketHandlePaths.isInternal(ticket.getHandlePath())
                ? "请填写终止原因（需用户明确不需要再处理）"
                : "请填写终止原因（填错或不再办理）");
        if (TicketHandlePaths.isInternal(ticket.getHandlePath())) {
            assertInternalCreateDepartment(ticket, "仅坐席部门可终止");
            assertInternalSecondaryOp(ticket);
            Map<String, Object> extra = secondaryExtra(request, null, null);
            extra.put("scope", "INTERNAL");
            appendEvent(ticket, "TERMINATE", "终止工单", content, extra);
            ticket.setTerminatedFlag("是");
            ticket.setTicketStatus(TicketStatus.CLOSED);
            ticket.setClosedAt(new Date());
            ticket.setCloserName(operatorDisplayName());
            ticket.setProcessStatus("termination");
            ticket.setCurrentNodeCode("TERMINATE");
            ticket.setCurrentNodeName("终止");
            ticketMapper.updateById(ticket);
            return ticketApplicationService.get(ticket.getId());
        }
        // 二级正式单须已推送；同步失败整单回滚，避免只关本地
        if ("formal".equalsIgnoreCase(blankTo(ticket.getTicketKind(), "formal"))) {
            assertInProgressFormal(ticket);
        }
        Map<String, Object> extra = secondaryExtra(request, null, null);
        appendEvent(ticket, "TERMINATE", "终止工单", content, extra);
        syncDispatchFlag(ticket, "TERMINATE", content);
        saveSecondaryOp(ticket, "TERMINATE", request, content, null, null);
        ticket.setTerminatedFlag("是");
        ticket.setTicketStatus(TicketStatus.CLOSED);
        ticket.setClosedAt(new Date());
        ticket.setCloserName(operatorDisplayName());
        ticket.setProcessStatus("termination");
        ticket.setCurrentNodeCode("TERMINATE");
        ticket.setCurrentNodeName("终止");
        ticketMapper.updateById(ticket);
        return ticketApplicationService.get(ticket.getId());
    }

    /** 内部二次操作：本系统落库，不推二级 */
    private void assertInternalSecondaryOp(Ticket ticket) {
        if (!TicketHandlePaths.isInternal(ticket.getHandlePath())) {
            return;
        }
        if (ticket.getTicketStatus() == TicketStatus.CLOSED || ticket.getTicketStatus() == TicketStatus.RESOLVED) {
            throw new ServiceException("工单已结束，不可催办/重发/终止");
        }
        String node = TicketHandlePaths.normalizeInternalNode(blankTo(ticket.getCurrentNodeName(), ""));
        if (TicketHandlePaths.NODE_CLOSED.equals(node) || "终止".equals(node)) {
            throw new ServiceException("工单已" + node + "，不可催办/重发/终止");
        }
        if ("是".equals(blankTo(ticket.getTerminatedFlag(), ""))) {
            throw new ServiceException("工单已终止，不可再操作");
        }
    }

    /**
     * 终止后重新派发：
     * - 内部：重开为待签收，清空办理进度，可再次签收/派工
     * - 二级：重开为待处理并清空外业单号，可再次推送二级
     */
    private TicketResponse redispatch(Ticket ticket, TicketProcessActionRequest request) {
        assertTerminatedForRedispatch(ticket);
        String content = firstNonBlank(request.getContent(), "终止后重新派发");
        Map<String, Object> extra = secondaryExtra(request, null, null);
        if (TicketHandlePaths.isInternal(ticket.getHandlePath())) {
            assertInternalCreateDepartment(ticket, "仅坐席部门可重新派发");
            extra.put("scope", "INTERNAL");
            resetInternalAfterTerminate(ticket);
            appendEvent(ticket, "REDISPATCH", "重新派发", content, extra);
            if (StringUtils.hasText(ticket.getAssignDeptCode())) {
                eventPublisher.publishEvent(new TicketInternalNoticeEvent(
                    TicketInternalNoticeEvent.ASSIGN_DEPT,
                    ticket.getId(),
                    ticket.getTicketNo(),
                    ticket.getAssignDeptCode(),
                    ticket.getAssignDeptName(),
                    null,
                    null,
                    safeOperatorId()
                ));
            }
            return ticketApplicationService.get(ticket.getId());
        }
        extra.put("scope", "SECONDARY");
        resetSecondaryAfterTerminate(ticket);
        appendEvent(ticket, "REDISPATCH", "重新派发", content, extra);
        return ticketApplicationService.get(ticket.getId());
    }

    private void assertTerminatedForRedispatch(Ticket ticket) {
        boolean terminatedFlag = "是".equals(blankTo(ticket.getTerminatedFlag(), ""));
        boolean terminatedNode = "终止".equals(blankTo(ticket.getCurrentNodeName(), ""));
        WaterTicketDispatch dispatch = findDispatch(ticket);
        boolean terminatedDispatch = dispatch != null
            && ("是".equals(blankTo(dispatch.getIsTerminated(), ""))
            || "终止".equals(blankTo(dispatch.getDispatchStatus(), "")));
        if (!(terminatedFlag || terminatedNode || terminatedDispatch)) {
            throw new ServiceException("仅已终止的工单可重新派发");
        }
        if (TicketHandlePaths.NODE_CLOSED.equals(blankTo(ticket.getCurrentNodeName(), ""))
            && ticket.getTicketStatus() == TicketStatus.RESOLVED
            && !terminatedFlag && !terminatedDispatch) {
            throw new ServiceException("已办结工单不可重新派发，仅终止单可重新派发");
        }
    }

    private void resetInternalAfterTerminate(Ticket ticket) {
        resetInternalToPendingSign(ticket, false);
    }

    /**
     * Reset internal handling progress to pending-sign.
     * @param keepResentFlag when true (RESEND), do not clear resent/urged flags here
     */
    private void resetInternalToPendingSign(Ticket ticket, boolean keepResentFlag) {
        LambdaUpdateWrapper<Ticket> update = new LambdaUpdateWrapper<Ticket>()
            .eq(Ticket::getId, ticket.getId())
            .set(Ticket::getTicketStatus, TicketStatus.OPEN)
            .set(Ticket::getProcessStatus, null)
            .set(Ticket::getTerminatedFlag, "否")
            .set(Ticket::getClosedAt, null)
            .set(Ticket::getCloserName, null)
            .set(Ticket::getResolvedAt, null)
            .set(Ticket::getCurrentNodeCode, "PENDING_SIGN")
            .set(Ticket::getCurrentNodeName, TicketHandlePaths.NODE_PENDING_SIGN)
            .set(Ticket::getSignPerson, null)
            .set(Ticket::getSignPhone, null)
            .set(Ticket::getSignTime, null)
            .set(Ticket::getAssignTime, null)
            .set(Ticket::getInternalHandlerId, null)
            .set(Ticket::getInternalHandlerName, null)
            .set(Ticket::getResponsiblePhone, null)
            .set(Ticket::getExpectedArrivalAt, null)
            .set(Ticket::getExpectedArrivalSystemAt, null)
            .set(Ticket::getArrivalAt, null)
            .set(Ticket::getActualArrivalSystemAt, null)
            .set(Ticket::getArrivalNote, null)
            .set(Ticket::getArrivalAttachments, null)
            .set(Ticket::getArrivePerson, null)
            .set(Ticket::getArrivePhone, null)
            .set(Ticket::getSkipArrival, false)
            .set(Ticket::getArrivalOnTime, null)
            .set(Ticket::getProcessAt, null)
            .set(Ticket::getProcessPerson, null)
            .set(Ticket::getProcessPhone, null)
            .set(Ticket::getCompleteAt, null)
            .set(Ticket::getCompletePerson, null)
            .set(Ticket::getCompletePhone, null)
            .set(Ticket::getCompleteNote, null)
            .set(Ticket::getCompleteAttachments, null)
            .set(Ticket::getEventCause, null)
            .set(Ticket::getHandleMeasure, null)
            .set(Ticket::getHandleResult, null)
            .set(Ticket::getHandleAttachments, null)
            .set(Ticket::getReportTime, null)
            .set(Ticket::getReporterName, null)
            .set(Ticket::getReportPhone, null)
            .set(Ticket::getReportSummary, null)
            .set(Ticket::getCloserPhone, null)
            .set(Ticket::getDispatchPerson, stageSupport.operatorName())
            .set(Ticket::getDispatchPhone, stageSupport.operatorPhone())
            .set(Ticket::getDispatchAt, new Date())
            .set(Ticket::getVisitMode, "NONE")
            .set(Ticket::getVisitStatus, "NONE")
            .set(Ticket::getClaimUserId, null)
            .set(Ticket::getClaimUserName, null)
            .set(Ticket::getClaimAt, null);
        if (!keepResentFlag) {
            update.set(Ticket::getUrgedFlag, "否").set(Ticket::getResentFlag, "否");
        }
        ticketMapper.update(null, update);
        ticket.setTicketStatus(TicketStatus.OPEN);
        ticket.setTerminatedFlag("否");
        ticket.setCurrentNodeName(TicketHandlePaths.NODE_PENDING_SIGN);
        ticket.setCurrentNodeCode("PENDING_SIGN");
        ticket.setClaimUserId(null);
        ticket.setClaimUserName(null);
        ticket.setClaimAt(null);
        ticket.setSignPerson(null);
        ticket.setSignTime(null);
        ticket.setInternalHandlerId(null);
        ticket.setInternalHandlerName(null);
    }

    /**
     * Optional re-assign department when resending.
     * Internal resend may only target non-pipe-network (internal) departments.
     */
    private void applySuggestedAssignDept(Ticket ticket, TicketProcessActionRequest request) {
        if (request == null) {
            return;
        }
        boolean changed = false;
        if (StringUtils.hasText(request.getSuggestedDeptCode())) {
            ticket.setAssignDeptCode(request.getSuggestedDeptCode().trim());
            changed = true;
        }
        if (StringUtils.hasText(request.getSuggestedDeptName())) {
            ticket.setAssignDeptName(request.getSuggestedDeptName().trim());
            changed = true;
        }
        if (!changed) {
            return;
        }
        if (TicketHandlePaths.isPipeNetworkDept(ticket.getAssignDeptName())) {
            throw new ServiceException("内部工单重发只能改内部部门，不能选择管网管理部");
        }
        ticket.setHandlePath(TicketHandlePaths.INTERNAL);
        ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
            .eq(Ticket::getId, ticket.getId())
            .set(Ticket::getAssignDeptCode, ticket.getAssignDeptCode())
            .set(Ticket::getAssignDeptName, ticket.getAssignDeptName())
            .set(Ticket::getHandlePath, TicketHandlePaths.INTERNAL)
            .set(Ticket::getCurrentNodeCode, "PENDING_SIGN")
            .set(Ticket::getCurrentNodeName, TicketHandlePaths.NODE_PENDING_SIGN));
        ticket.setCurrentNodeCode("PENDING_SIGN");
        ticket.setCurrentNodeName(TicketHandlePaths.NODE_PENDING_SIGN);
    }

    private void resetSecondaryAfterTerminate(Ticket ticket) {
        LambdaUpdateWrapper<Ticket> update = new LambdaUpdateWrapper<Ticket>()
            .eq(Ticket::getId, ticket.getId())
            .set(Ticket::getTicketStatus, TicketStatus.OPEN)
            .set(Ticket::getProcessStatus, null)
            .set(Ticket::getTerminatedFlag, "否")
            .set(Ticket::getClosedAt, null)
            .set(Ticket::getCloserName, null)
            .set(Ticket::getResolvedAt, null)
            .set(Ticket::getExternalTicketNo, null)
            .set(Ticket::getVisitMode, "NONE")
            .set(Ticket::getVisitStatus, "NONE")
            .set(Ticket::getUrgedFlag, "否")
            .set(Ticket::getResentFlag, "否");
        ticketMapper.update(null, update);
        ticket.setTicketStatus(TicketStatus.OPEN);
        ticket.setTerminatedFlag("否");
        ticket.setExternalTicketNo(null);

        WaterTicketDispatch dispatch = findDispatch(ticket);
        if (dispatch != null) {
            LambdaUpdateWrapper<WaterTicketDispatch> dispatchUpdate = new LambdaUpdateWrapper<WaterTicketDispatch>()
                .eq(WaterTicketDispatch::getId, dispatch.getId())
                .set(WaterTicketDispatch::getIsTerminated, "否")
                .set(WaterTicketDispatch::getDispatchStatus, "未推送")
                .set(WaterTicketDispatch::getExternalTicketNo, null)
                .set(WaterTicketDispatch::getCloseTime, null)
                .set(WaterTicketDispatch::getCloser, null)
                .set(WaterTicketDispatch::getUrged, "否")
                .set(WaterTicketDispatch::getResent, "否");
            dispatchMapper.update(null, dispatchUpdate);
        }
        // 允许再次手动推送：清空自动派单占用态
        if (jdbcTemplate != null && ticket.getId() != null) {
            try {
                jdbcTemplate.update("""
                    UPDATE cc_ticket_routing_result
                    SET auto_dispatch_state = NULL, auto_dispatch_department = NULL, auto_dispatch_time = NULL
                    WHERE ticket_id = ?
                    """, ticket.getId());
            } catch (Exception ignored) {
                // 无路由表或无记录时忽略
            }
        }
    }

    private TicketResponse follow(Ticket ticket, TicketProcessActionRequest request) {
        assertActive(ticket);
        if (TicketHandlePaths.isInternal(ticket.getHandlePath())
            && !TicketHandlePaths.isPipeNetworkDept(ticket.getAssignDeptName())) {
            return followInternal(ticket, request);
        }
        throw new ServiceException("管网二级工单无跟进接口，填错请终止后重发");
    }

    private void assertInProgressFormal(Ticket ticket) {
        String kind = blankTo(ticket.getTicketKind(), "formal");
        if (!"formal".equalsIgnoreCase(kind)) {
            throw new ServiceException("仅正式交办工单支持催办/重发/终止");
        }
        WaterTicketDispatch dispatch = findDispatch(ticket);
        if (dispatch == null || !StringUtils.hasText(dispatch.getExternalTicketNo())) {
            throw new ServiceException("尚未推送二级工单，无法催办/重发/终止");
        }
        String status = blankTo(dispatch.getDispatchStatus(), "");
        if ("办结".equals(status) || "终止".equals(status)) {
            throw new ServiceException("工单已" + status + "，不可再催办/重发/终止");
        }
    }

    private Map<String, Object> secondaryExtra(TicketProcessActionRequest request, String category, String topic) {
        Map<String, Object> extra = new LinkedHashMap<>();
        if (StringUtils.hasText(request.getCallerNumber())) {
            extra.put("callerNumber", request.getCallerNumber().trim());
        }
        if (StringUtils.hasText(category)) {
            extra.put("bizCategory", category);
        }
        if (StringUtils.hasText(topic)) {
            extra.put("bizTopic", topic);
        }
        if (StringUtils.hasText(request.getDistrict())) {
            extra.put("district", request.getDistrict().trim());
        }
        return extra;
    }

    private void saveSecondaryOp(Ticket ticket, String opType, TicketProcessActionRequest request,
                                 String content, String category, String topic) {
        WaterTicketDispatch dispatch = findDispatch(ticket);
        WaterTicketSecondaryOp row = new WaterTicketSecondaryOp();
        row.setTicketId(ticket.getId());
        row.setTicketNo(ticket.getTicketNo());
        row.setExternalTicketNo(dispatch == null ? ticket.getExternalTicketNo() : dispatch.getExternalTicketNo());
        row.setOpType(opType);
        row.setCallerNumber(blankTo(request.getCallerNumber(), ticket.getCallerNumber()));
        row.setBizCategory(category);
        row.setBizTopic(topic);
        row.setDistrict(blankTo(request.getDistrict(), ticket.getDistrict()));
        if ("RESEND".equals(opType)) {
            row.setSuggestedDeptCode(trimToNull(request.getSuggestedDeptCode()));
            row.setSuggestedDeptName(trimToNull(request.getSuggestedDeptName()));
        }
        row.setContent(content);
        row.setSyncStatus("LOCAL");
        secondaryOpMapper.insert(row);

        // 未推二级：跟进可仅本地；催办/重发/终止（正式单）前面已校验，此处兜底
        if (dispatch == null || !StringUtils.hasText(row.getExternalTicketNo())) {
            if ("URGE".equals(opType) || "RESEND".equals(opType) || "TERMINATE".equals(opType)) {
                throw new ServiceException("尚未推送二级工单，无法" + secondaryOpLabel(opType));
            }
            row.setSyncStatus("LOCAL");
            row.setSyncMessage("未推送二级，仅本地子表");
            secondaryOpMapper.updateById(row);
            return;
        }
        try {
            WaterDtos.TicketSecondaryOpRequest payload = new WaterDtos.TicketSecondaryOpRequest();
            payload.setOpType(opType);
            payload.setTicketNo(ticket.getTicketNo());
            payload.setTicketId(ticket.getId());
            payload.setExternalTicketNo(row.getExternalTicketNo());
            payload.setCallerNumber(row.getCallerNumber());
            payload.setBizCategory(row.getBizCategory());
            payload.setBizTopic(row.getBizTopic());
            payload.setDistrict(row.getDistrict());
            payload.setSuggestedDeptCode(row.getSuggestedDeptCode());
            payload.setSuggestedDeptName(row.getSuggestedDeptName());
            payload.setContent(content);
            payload.setOperatedAt(LocalDateTime.now().format(TS));
            payload.setOperatorName(operatorDisplayName());
            Long operatorId = safeOperatorId();
            if (operatorId != null) {
                payload.setOperatorId(String.valueOf(operatorId));
            }
            WaterDtos.TicketSecondaryOpResult result = waterIntegrationService.pushSecondaryOp(payload);
            if (!Boolean.TRUE.equals(result.getAccepted())) {
                throw new ServiceException(firstNonBlank(result.getMessage(), "二级系统未受理" + secondaryOpLabel(opType)));
            }
            row.setSyncStatus("SYNCED");
            row.setSyncMessage(firstNonBlank(result.getMessage(), result.getExternalOpNo()));
            row.setSyncedAt(new Date());
            secondaryOpMapper.updateById(row);
        } catch (ServiceException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ServiceException("同步二级失败：" + (ex.getMessage() == null ? secondaryOpLabel(opType) : ex.getMessage()));
        }
    }

    private String secondaryOpLabel(String opType) {
        return switch (blankTo(opType, "")) {
            case "URGE" -> "催办";
            case "RESEND" -> "重发";
            case "TERMINATE" -> "终止";
            case "FOLLOW" -> "跟进";
            default -> "二次操作";
        };
    }

    private TicketResponse audit(Ticket ticket, TicketProcessActionRequest request) {
        if (!"GOV_12345".equalsIgnoreCase(blankTo(ticket.getCallSource(), ""))
            && !"MEDIA".equalsIgnoreCase(blankTo(ticket.getCallSource(), ""))) {
            throw new ServiceException("仅12345/媒体来源工单需要审核");
        }
        String level = blankTo(request.getAuditLevel(), "").toUpperCase(Locale.ROOT);
        if (!"SECTION".equals(level) && !"DIRECTOR".equals(level)) {
            throw new ServiceException("审核级别请选择科室审核或科长审核");
        }
        String levelLabel = auditLevelLabel(level);
        String content = blankTo(request.getContent(), levelLabel + "通过");
        String next = "SECTION".equals(level) ? "SECTION_PASS" : "DIRECTOR_PASS";
        if ("DIRECTOR".equals(level) && !"SECTION_PASS".equalsIgnoreCase(blankTo(ticket.getAuditStatus(), ""))) {
            // 允许直接科长审，但记录为科长通过
            next = "DIRECTOR_PASS";
        }
        ticket.setAuditStatus(next);
        if ("NONE".equalsIgnoreCase(blankTo(ticket.getReturnStatus(), "NONE")) || !StringUtils.hasText(ticket.getReturnStatus())) {
            ticket.setReturnStatus("PENDING");
        }
        ticketMapper.updateById(ticket);
        appendEvent(ticket, "AUDIT", levelLabel, content, Map.of("auditLevel", level, "auditStatus", next));
        return ticketApplicationService.get(ticket.getId());
    }

    private TicketResponse returnSource(Ticket ticket, TicketProcessActionRequest request) {
        String channel = firstNonBlank(request.getReturnChannel(), ticket.getCallSource(), "OTHER");
        if ("USER".equalsIgnoreCase(channel)) {
            channel = "OTHER";
        }
        if ("GOV_12345".equalsIgnoreCase(channel) || "12345".equalsIgnoreCase(channel)) {
            channel = "GOV_12345";
            if (!"DIRECTOR_PASS".equalsIgnoreCase(blankTo(ticket.getAuditStatus(), ""))
                && !"SECTION_PASS".equalsIgnoreCase(blankTo(ticket.getAuditStatus(), ""))) {
                throw new ServiceException("12345工单请先完成审核再回传");
            }
        }
        if ("MEDIA".equalsIgnoreCase(channel) && ticket.getMediaChecked() == null) {
            throw new ServiceException("媒体汇报请先完成刊登核对");
        }
        String content = firstNonBlank(request.getReturnContent(), request.getContent());
        if (!StringUtils.hasText(content)) {
            throw new ServiceException("请填写回传内容");
        }
        ticket.setReturnChannel(channel.toUpperCase(Locale.ROOT));
        ticket.setReturnRefNo(trimToNull(request.getReturnRefNo()));
        ticket.setReturnContent(content.trim());
        ticket.setReturnStatus("DONE");
        ticketMapper.updateById(ticket);
        appendEvent(ticket, "RETURN", "回传来源", content.trim(), Map.of(
            "returnChannel", ticket.getReturnChannel(),
            "returnRefNo", nullToEmpty(ticket.getReturnRefNo())));
        return ticketApplicationService.get(ticket.getId());
    }

    private TicketResponse mediaCheck(Ticket ticket, TicketProcessActionRequest request) {
        if (!"MEDIA".equalsIgnoreCase(blankTo(ticket.getCallSource(), ""))) {
            throw new ServiceException("仅媒体来源工单需要刊登核对");
        }
        boolean checked = Boolean.TRUE.equals(request.getMediaChecked());
        ticket.setMediaChecked(checked ? 1 : 0);
        ticket.setMediaCheckNote(trimToNull(firstNonBlank(request.getMediaCheckNote(), request.getContent())));
        ticketMapper.updateById(ticket);
        appendEvent(ticket, "MEDIA_CHECK", "媒体刊登核对",
            checked ? "已核对刊登情况" : "标记未刊登/待核对",
            Map.of("mediaChecked", checked, "note", nullToEmpty(ticket.getMediaCheckNote())));
        return ticketApplicationService.get(ticket.getId());
    }

    private TicketResponse visitMode(Ticket ticket, TicketProcessActionRequest request) {
        assertInternalCreateDepartment(ticket, "仅坐席部门可回访分流");
        assertFormalReportedForVisit(ticket);
        String mode = blankTo(request.getVisitMode(), "").toUpperCase(Locale.ROOT);
        if (!List.of("NONE", "MANUAL", "AI").contains(mode)) {
            mode = suggestVisitMode(ticket);
        }
        ticket.setVisitMode(mode);
        ticket.setVisitStatus(TicketApplicationServiceImpl.visitStatusFromMode(mode));
        ticketMapper.updateById(ticket);
        String content = firstNonBlank(request.getContent(), "回访方式：" + visitModeLabel(mode));
        appendEvent(ticket, "VISIT", "回访分流", content, Map.of("visitMode", mode, "visitStatus", ticket.getVisitStatus()));
        if ("AI".equals(mode)) {
            eventPublisher.publishEvent(new TicketAiVisitArmRequested(TenantHelper.getTenantId(), ticket.getId()));
        }
        return ticketApplicationService.get(ticket.getId());
    }

    /** 正式单需到达回访触发节点后方可回访；内部看本系统节点，二级看派单状态 */
    private void assertFormalReportedForVisit(Ticket ticket) {
        if (!WaterVisitSupport.isFormalTicket(ticket)) {
            return;
        }
        if (TicketHandlePaths.isInternal(ticket.getHandlePath())) {
            String node = blankTo(ticket.getCurrentNodeName(), "");
            if (waterVisitPolicyService.isVisitTriggerReady(node)
                || TicketHandlePaths.NODE_CLOSED.equals(node)
                || "终止".equals(node)) {
                return;
            }
            throw new ServiceException("内部正式单需到达回访触发节点后方可回访或登记满意度");
        }
        WaterTicketDispatch dispatch = findDispatch(ticket);
        String status = dispatch == null ? "" : blankTo(dispatch.getDispatchStatus(), "");
        if (!(status.contains("上报") || "办结".equals(status) || "已办结".equals(status))) {
            throw new ServiceException("正式单需二级上报后方可回访或登记满意度");
        }
    }

    private String visitModeLabel(String mode) {
        return switch (blankTo(mode, "").toUpperCase(Locale.ROOT)) {
            case "MANUAL" -> "人工回访";
            case "AI" -> "智能体回访";
            case "NONE" -> "暂不回访";
            default -> "未指定";
        };
    }

    private String auditLevelLabel(String level) {
        return switch (blankTo(level, "").toUpperCase(Locale.ROOT)) {
            case "SECTION" -> "科室审核";
            case "DIRECTOR" -> "科长审核";
            default -> "审核";
        };
    }

    private String editFieldLabel(String field) {
        return switch (blankTo(field, "")) {
            case "bizCategory" -> "业务类别";
            case "bizTopic" -> "二级主题";
            case "callReason" -> "问题描述";
            case "callerNumber" -> "来电号码";
            case "accountNo" -> "户号";
            case "district" -> "所属区域";
            case "contactName" -> "联系人";
            case "contactPhone" -> "联系电话";
            case "address" -> "联系地址";
            case "communityName" -> "小区名称";
            case "callSource" -> "工单来源";
            case "urgencyLevelId", "urgencyName" -> "紧急程度";
            default -> field;
        };
    }

    private String operatorDisplayName() {
        try {
            var user = LoginHelper.getLoginUser();
            if (user != null && StringUtils.hasText(user.getNickname())) {
                return user.getNickname();
            }
            String username = LoginHelper.getUsername();
            if (StringUtils.hasText(username)) {
                return username;
            }
        } catch (Exception ignored) {
            // 外呼回写等无登录上下文时记为系统
        }
        return "系统";
    }

    private TicketResponse satisfaction(Ticket ticket, TicketProcessActionRequest request) {
        assertInternalCreateDepartment(ticket, "仅坐席部门可登记满意度");
        assertFormalReportedForVisit(ticket);
        if (!StringUtils.hasText(request.getSatisfaction()) && !StringUtils.hasText(request.getCustomerOpinion())) {
            throw new ServiceException("请填写满意度或客户意见");
        }
        if (StringUtils.hasText(request.getSatisfaction())) {
            ticket.setAiSatisfaction(request.getSatisfaction().trim());
        }
        if (StringUtils.hasText(request.getCustomerOpinion())) {
            ticket.setAiCustomerOpinion(request.getCustomerOpinion().trim());
        }
        // 人工登记满意度视为完成回访；未分流时默认记为人工回访
        if (!StringUtils.hasText(ticket.getVisitMode()) || "NONE".equalsIgnoreCase(ticket.getVisitMode().trim())) {
            ticket.setVisitMode("MANUAL");
        }
        if (StringUtils.hasText(ticket.getAiSatisfaction()) || StringUtils.hasText(ticket.getAiCustomerOpinion())) {
            ticket.setVisitStatus("DONE");
        }
        ticketMapper.updateById(ticket);
        appendEvent(ticket, "SATISFACTION", "满意度/客户意见",
            "满意度：" + nullToDash(ticket.getAiSatisfaction()) + "；意见：" + nullToDash(ticket.getAiCustomerOpinion()),
            Map.of(
                "satisfaction", nullToEmpty(ticket.getAiSatisfaction()),
                "customerOpinion", nullToEmpty(ticket.getAiCustomerOpinion()),
                "visitStatus", nullToEmpty(ticket.getVisitStatus())));
        syncDispatchSatisfaction(ticket);
        return ticketApplicationService.get(ticket.getId());
    }

    private TicketResponse followInternal(Ticket ticket, TicketProcessActionRequest request) {
        assertInternalNodeActor(ticket, "FOLLOW");
        String content = requireContent(request.getContent(), "请填写跟进内容");
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("action", "FOLLOW");
        extra.put("fromNode", TicketHandlePaths.normalizeInternalNode(blankTo(ticket.getCurrentNodeName(), "")));
        String deptName = blankTo(ticket.getAssignDeptName(), "");
        try {
            var user = LoginHelper.getLoginUser();
            if (user != null && StringUtils.hasText(user.getDeptName())) {
                deptName = user.getDeptName().trim();
            }
        } catch (Exception ignored) {
            // keep assign dept
        }
        extra.put("deptName", deptName);
        if (StringUtils.hasText(request.getAttachments())) {
            extra.put("attachments", request.getAttachments().trim());
        }
        appendEvent(ticket, "INTERNAL_FOLLOW", "跟进", content, extra);
        return ticketApplicationService.get(ticket.getId());
    }

    private TicketResponse editContent(Ticket ticket, TicketProcessActionRequest request) {
        if (!TicketHandlePaths.isInternal(ticket.getHandlePath())
            || TicketHandlePaths.isPipeNetworkDept(ticket.getAssignDeptName())) {
            throw new ServiceException("当前仅内部工单支持修改受理信息");
        }
        assertInternalCreateDepartment(ticket, "仅坐席部门可修改受理信息");
        assertInternalSecondaryOp(ticket);

        Map<String, Object> changes = new LinkedHashMap<>();
        applyEditText(changes, "callerNumber", ticket.getCallerNumber(), request.getCallerNumber(), ticket::setCallerNumber);
        applyEditText(changes, "accountNo", ticket.getAccountNo(), request.getAccountNo(), ticket::setAccountNo);
        applyEditOption(changes, "district", ticket, ticket.getDistrict(), request.getDistrict(), "district", ticket::setDistrict);
        applyEditOption(changes, "bizCategory", ticket, ticket.getBizCategory(), request.getBizCategory(), "bizCategory", ticket::setBizCategory);
        applyEditOption(changes, "bizTopic", ticket, ticket.getBizTopic(), request.getBizTopic(), "bizTopic", ticket::setBizTopic);
        applyEditText(changes, "callReason", ticket.getCallReason(), request.getCallReason(), ticket::setCallReason);
        applyEditCallSource(changes, ticket, request.getCallSource());
        if (StringUtils.hasText(request.getContactPhone())
            && !StringUtils.hasText(request.getCallerNumber())) {
            applyEditText(changes, "callerNumber", ticket.getCallerNumber(), request.getContactPhone(), ticket::setCallerNumber);
        }
        if (request.getUrgencyLevelId() != null
            && !request.getUrgencyLevelId().equals(ticket.getUrgencyLevelId())) {
            ticketUrgencyLevelService.applyToTicket(ticket, request.getUrgencyLevelId());
            changes.put("urgencyLevelId", request.getUrgencyLevelId());
            changes.put("urgencyName", ticket.getUrgencyName());
        }

        Map<String, Object> formData = new LinkedHashMap<>(
            formSubmissionService.getFormData(FormBusinessType.TICKET, ticket.getId()));
        boolean formChanged = syncEditFormFields(ticket, request, formData, changes);
        formChanged |= normalizeExistingFormOptions(ticket, formData);
        if (changes.isEmpty() && !formChanged && !StringUtils.hasText(request.getContent())) {
            throw new ServiceException("没有可修改的内容");
        }
        ticketMapper.updateById(ticket);
        if (formChanged && ticket.getTemplateId() != null) {
            formSubmissionService.validateAndSave(ticket.getTemplateId(), FormBusinessType.TICKET, ticket.getId(), formData);
        }
        String changedLabels = changes.keySet().stream().map(this::editFieldLabel).reduce((a, b) -> a + "、" + b).orElse("");
        appendEvent(ticket, "EDIT", "修改工单内容",
            firstNonBlank(request.getContent(), StringUtils.hasText(changedLabels) ? "修改字段：" + changedLabels : "修改工单内容"),
            changes);
        return ticketApplicationService.get(ticket.getId());
    }

    private void applyEditText(Map<String, Object> changes, String key, String current, String incoming,
                               java.util.function.Consumer<String> setter) {
        if (incoming == null) {
            return;
        }
        String next = incoming.trim();
        String prev = current == null ? "" : current.trim();
        if (next.equals(prev)) {
            return;
        }
        setter.accept(next.isEmpty() ? null : next);
        changes.put(key, next);
    }

    private void applyEditOption(Map<String, Object> changes, String key, Ticket ticket, String current, String incoming,
                                 String kind, java.util.function.Consumer<String> setter) {
        if (incoming == null) {
            return;
        }
        String next = normalizeTicketOption(ticket, incoming.trim(), kind);
        String prev = current == null ? "" : current.trim();
        String prevNorm = normalizeTicketOption(ticket, prev, kind);
        if (blankTo(next, "").equals(blankTo(prevNorm, "")) || blankTo(next, "").equals(prev)) {
            return;
        }
        setter.accept(StringUtils.hasText(next) ? next : null);
        changes.put(key, next);
    }

    private void applyEditCallSource(Map<String, Object> changes, Ticket ticket, String incoming) {
        if (incoming == null) {
            return;
        }
        String next = incoming.trim();
        String prev = blankTo(ticket.getCallSource(), "");
        if (next.equalsIgnoreCase(prev)) {
            return;
        }
        ticket.setCallSource(next.isEmpty() ? null : next);
        changes.put("callSource", next);
    }

    private boolean normalizeExistingFormOptions(Ticket ticket, Map<String, Object> formData) {
        if (ticket.getTemplateId() == null || formData == null || formData.isEmpty()) {
            return false;
        }
        String tenant = TenantHelper.getTenantId();
        List<Map<String, Object>> fields = loadTemplateFields(ticket.getTemplateId(), tenant);
        boolean changed = false;
        for (Map<String, Object> field : fields) {
            String fieldCode = String.valueOf(field.getOrDefault("field_code", "")).trim();
            if (!StringUtils.hasText(fieldCode) || !formData.containsKey(fieldCode)) {
                continue;
            }
            Object current = formData.get(fieldCode);
            if (current == null) {
                continue;
            }
            String prev = String.valueOf(current).trim();
            if (!StringUtils.hasText(prev)) {
                continue;
            }
            String next = normalizeFormOption(ticket.getTemplateId(), fieldCode, prev, fields);
            if (!prev.equals(next)) {
                formData.put(fieldCode, next);
                changed = true;
            }
        }
        return changed;
    }

    private boolean syncEditFormFields(Ticket ticket, TicketProcessActionRequest request,
                                       Map<String, Object> formData, Map<String, Object> changes) {
        if (ticket.getTemplateId() == null) {
            return false;
        }
        String tenant = TenantHelper.getTenantId();
        TicketMapper.TicketBusinessFields mapping = StringUtils.hasText(tenant)
            ? ticketMapper.selectTicketBusinessFields(tenant, ticket.getTemplateId())
            : null;
        List<Map<String, Object>> fields = loadTemplateFields(ticket.getTemplateId(), tenant);
        boolean changed = false;
        Long templateId = ticket.getTemplateId();
        changed |= putMappedFormValue(templateId, formData, fields, mapping == null ? null : mapping.categoryField(),
            new String[] {"bizCategory", "level1"}, new String[] {"工单类别", "工单类型", "业务类型"},
            request.getBizCategory(), changes, "bizCategory");
        changed |= putMappedFormValue(templateId, formData, fields, mapping == null ? null : mapping.topicField(),
            new String[] {"bizTopic", "level2"}, new String[] {"工单主题", "业务主题"},
            request.getBizTopic(), changes, "bizTopic");
        changed |= putMappedFormValue(templateId, formData, fields, mapping == null ? null : mapping.regionField(),
            new String[] {"district", "region"}, new String[] {"所属区域", "区域"},
            request.getDistrict(), changes, "district");
        changed |= putMappedFormValue(templateId, formData, fields, mapping == null ? null : mapping.reasonField(),
            new String[] {"callReason", "issueDescription"}, new String[] {"问题描述", "来电原因"},
            request.getCallReason(), changes, "callReason");
        changed |= putMappedFormValue(templateId, formData, fields, mapping == null ? null : mapping.accountField(),
            new String[] {"accountNo"}, new String[] {"户号"},
            request.getAccountNo(), changes, "accountNo");
        changed |= putMappedFormValue(templateId, formData, fields, mapping == null ? null : mapping.phoneField(),
            new String[] {"contactPhone", "phone", "callerNumber"}, new String[] {"联系电话"},
            firstNonBlank(request.getContactPhone(), request.getCallerNumber()), changes, "contactPhone");
        changed |= putMappedFormValue(templateId, formData, fields, null,
            new String[] {"contactName", "customerName"}, new String[] {"联系人", "客户姓名"},
            request.getContactName(), changes, "contactName");
        changed |= putMappedFormValue(templateId, formData, fields, null,
            new String[] {"address", "contactAddress"}, new String[] {"联系地址", "地址"},
            request.getAddress(), changes, "address");
        changed |= putMappedFormValue(templateId, formData, fields, null,
            new String[] {"communityName", "community", "estateName"}, new String[] {"小区名称", "小区"},
            request.getCommunityName(), changes, "communityName");
        changed |= putMappedFormValue(templateId, formData, fields, null,
            new String[] {"callSource", "sourceChannel", "ticketSource"}, new String[] {"工单来源", "来源"},
            request.getCallSource(), changes, "callSource");
        return changed;
    }

    private boolean putMappedFormValue(Long templateId, Map<String, Object> formData, List<Map<String, Object>> fields,
                                       String mappedCode, String[] codes, String[] labels, String incoming,
                                       Map<String, Object> changes, String changeKey) {
        if (incoming == null) {
            return false;
        }
        String fieldCode = resolveFormFieldCode(fields, mappedCode, codes, labels);
        if (!StringUtils.hasText(fieldCode)) {
            return false;
        }
        String next = normalizeFormOption(templateId, fieldCode, incoming.trim(), fields);
        Object current = formData.get(fieldCode);
        String prev = current == null ? "" : String.valueOf(current).trim();
        if (next.equals(prev)) {
            return false;
        }
        formData.put(fieldCode, next);
        changes.putIfAbsent(changeKey, next);
        return true;
    }

    private String resolveFormFieldCode(List<Map<String, Object>> fields, String mappedCode,
                                        String[] codes, String[] labels) {
        if (StringUtils.hasText(mappedCode)) {
            return mappedCode.trim();
        }
        for (Map<String, Object> field : fields) {
            String code = String.valueOf(field.getOrDefault("field_code", "")).trim();
            String name = String.valueOf(field.getOrDefault("field_name", "")).trim();
            for (String item : codes) {
                if (item.equals(code)) {
                    return code;
                }
            }
            for (String label : labels) {
                if (label.equals(name)) {
                    return code;
                }
            }
        }
        return null;
    }

    private String normalizeTicketOption(Ticket ticket, String incoming, String kind) {
        if (!StringUtils.hasText(incoming) || ticket.getTemplateId() == null) {
            return incoming;
        }
        String tenant = TenantHelper.getTenantId();
        TicketMapper.TicketBusinessFields mapping = StringUtils.hasText(tenant)
            ? ticketMapper.selectTicketBusinessFields(tenant, ticket.getTemplateId())
            : null;
        List<Map<String, Object>> fields = loadTemplateFields(ticket.getTemplateId(), tenant);
        String fieldCode = switch (kind) {
            case "bizCategory" -> resolveFormFieldCode(fields, mapping == null ? null : mapping.categoryField(),
                new String[] {"bizCategory", "level1"}, new String[] {"工单类别", "工单类型", "业务类型"});
            case "bizTopic" -> resolveFormFieldCode(fields, mapping == null ? null : mapping.topicField(),
                new String[] {"bizTopic", "level2"}, new String[] {"工单主题", "业务主题"});
            case "district" -> resolveFormFieldCode(fields, mapping == null ? null : mapping.regionField(),
                new String[] {"district", "region"}, new String[] {"所属区域", "区域"});
            default -> null;
        };
        return normalizeFormOption(ticket.getTemplateId(), fieldCode, incoming.trim(), fields);
    }

    private String normalizeFormOption(Long templateId, String fieldCode, String incoming, List<Map<String, Object>> fields) {
        if (templateId == null || !StringUtils.hasText(fieldCode) || !StringUtils.hasText(incoming)) {
            return incoming;
        }
        boolean knownField = fields.stream().anyMatch(field ->
            fieldCode.equals(String.valueOf(field.getOrDefault("field_code", "")).trim()));
        if (!knownField) {
            return incoming;
        }
        List<Map<String, Object>> options = jdbcTemplate.queryForList("""
            SELECT o.option_value, o.option_label
            FROM cc_form_field f
            JOIN cc_form_field_option o ON o.field_id = f.id AND o.deleted = 0
            WHERE f.template_id = ? AND f.field_code = ? AND f.deleted = 0
            """, templateId, fieldCode);
        for (Map<String, Object> option : options) {
            String value = String.valueOf(option.getOrDefault("option_value", "")).trim();
            String label = String.valueOf(option.getOrDefault("option_label", "")).trim();
            if (incoming.equals(value) || incoming.equals(label) || districtAliasMatch(incoming, label)) {
                return value;
            }
        }
        return incoming;
    }

    private boolean districtAliasMatch(String incoming, String label) {
        String left = districtAlias(incoming);
        String right = districtAlias(label);
        return StringUtils.hasText(left) && left.equals(right);
    }

    private String districtAlias(String raw) {
        if (!StringUtils.hasText(raw)) {
            return "";
        }
        return switch (raw.trim()) {
            case "eastDistrict", "east", "东区", "城东区" -> "城东区";
            case "westDistrict", "west", "西区", "城西区" -> "城西区";
            case "northDistrict", "north", "北区", "城北区" -> "城北区";
            case "southDistrict", "southNewDistrict", "南区", "城南新区" -> "城南新区";
            case "haihuNewDistrict", "海湖新区" -> "海湖新区";
            case "economicDevelopmentZone", "经开区" -> "经开区";
            case "biotechPark", "生物园区" -> "生物园区";
            case "equipmentPark", "装备园区" -> "装备园区";
            case "duoba", "多巴" -> "多巴";
            case "other", "其他" -> "其他";
            default -> raw.trim();
        };
    }

    private List<Map<String, Object>> loadTemplateFields(Long templateId, String tenant) {
        if (templateId == null) {
            return List.of();
        }
        if (StringUtils.hasText(tenant)) {
            return jdbcTemplate.queryForList("""
                SELECT field_code, field_name
                FROM cc_form_field
                WHERE tenant_id = ? AND template_id = ? AND deleted = 0
                """, tenant, templateId);
        }
        return jdbcTemplate.queryForList("""
            SELECT field_code, field_name
            FROM cc_form_field
            WHERE template_id = ? AND deleted = 0
            """, templateId);
    }

    private void syncDispatchFlag(Ticket ticket, String action, String content) {
        WaterTicketDispatch dispatch = findDispatch(ticket);
        if (dispatch == null) {
            return;
        }
        if ("URGE".equals(action)) {
            dispatch.setUrged("是");
        } else if ("RESEND".equals(action)) {
            dispatch.setResent("是");
        } else if ("TERMINATE".equals(action)) {
            dispatch.setIsTerminated("是");
            dispatch.setDispatchStatus("终止");
            dispatch.setCloseTime(new Date());
            dispatch.setCloser(LoginHelper.getUsername());
        }
        List<Map<String, Object>> events = readEvents(dispatch.getEventsJson());
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("type", action);
        item.put("time", LocalDateTime.now().toString());
        item.put("who", LoginHelper.getUsername());
        item.put("content", content);
        events.add(0, item);
        dispatch.setEventsJson(JsonUtils.toJsonString(events));
        dispatchMapper.updateById(dispatch);
    }

    private void syncDispatchSatisfaction(Ticket ticket) {
        WaterTicketDispatch dispatch = findDispatch(ticket);
        if (dispatch == null) {
            return;
        }
        if (StringUtils.hasText(ticket.getAiSatisfaction())) {
            dispatch.setSatisfaction(ticket.getAiSatisfaction());
        }
        if (StringUtils.hasText(ticket.getAiCustomerOpinion())) {
            dispatch.setUserOpinion(ticket.getAiCustomerOpinion());
        }
        dispatchMapper.updateById(dispatch);
    }

    private WaterTicketDispatch findDispatch(Ticket ticket) {
        LambdaQueryWrapper<WaterTicketDispatch> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(ticket.getExternalTicketNo())) {
            wrapper.eq(WaterTicketDispatch::getExternalTicketNo, ticket.getExternalTicketNo());
        } else {
            wrapper.eq(WaterTicketDispatch::getTicketNo, ticket.getTicketNo());
        }
        wrapper.last("LIMIT 1");
        return dispatchMapper.selectOne(wrapper);
    }

    private List<Map<String, Object>> readEvents(String json) {
        if (!StringUtils.hasText(json)) {
            return new ArrayList<>();
        }
        try {
            List<Map<String, Object>> list = JsonUtils.parseObject(json, new TypeReference<List<Map<String, Object>>>() {
            });
            return list == null ? new ArrayList<>() : new ArrayList<>(list);
        } catch (Exception ignored) {
            return new ArrayList<>();
        }
    }

    private void appendEvent(Ticket ticket, String type, String title, String content, Map<String, Object> extra) {
        TicketProcessEvent event = new TicketProcessEvent();
        event.setTicketId(ticket.getId());
        event.setTicketNo(ticket.getTicketNo());
        event.setEventType(type);
        event.setTitle(title);
        event.setContent(content);
        event.setExtraJson(extra == null || extra.isEmpty() ? null : JsonUtils.toJsonString(extra));
        event.setOperatorId(safeOperatorId());
        event.setOperatorName(operatorDisplayName());
        eventMapper.insert(event);
    }

    private Long safeOperatorId() {
        try {
            return LoginHelper.isLogin() ? LoginHelper.getUserId() : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private Ticket requireTicket(Long id) {
        Ticket ticket = LoginHelper.isLogin()
            ? ticketMapper.selectDataScopeById(id)
            : ticketMapper.selectById(id);
        if (ticket == null) {
            throw new ServiceException("工单不存在或无权访问");
        }
        return ticket;
    }

    private void assertActive(Ticket ticket) {
        if (ticket.getTicketStatus() == TicketStatus.CLOSED) {
            throw new ServiceException("已关闭工单不可操作");
        }
        WaterTicketDispatch dispatch = findDispatch(ticket);
        if (dispatch != null && "是".equals(dispatch.getIsTerminated())) {
            throw new ServiceException("二级已终止，不可再催办/重发/终止");
        }
    }

    private String requireContent(String content, String message) {
        if (!StringUtils.hasText(content)) {
            throw new ServiceException(message);
        }
        return content.trim();
    }

    private String suggestVisitMode(Ticket ticket) {
        String channel = waterVisitPolicyService.suggestVisitMode(ticket);
        return "AI".equalsIgnoreCase(channel) ? "AI" : "MANUAL";
    }

    private String inferSatisfaction(String text) {
        if (!StringUtils.hasText(text)) {
            return "未知";
        }
        String t = text.toLowerCase(Locale.ROOT);
        if (containsAny(t, "非常满意", "很满意", "满意", "不错", "感谢", "谢谢")) {
            return "满意";
        }
        if (containsAny(t, "不满意", "投诉", "气愤", "太差", "不行", "态度差")) {
            return "不满意";
        }
        if (containsAny(t, "一般", "还行", "凑合")) {
            return "一般";
        }
        return "未知";
    }

    private String summarizeOpinion(String text) {
        if (!StringUtils.hasText(text)) {
            return "";
        }
        String trimmed = text.trim().replaceAll("\\s+", " ");
        return trimmed.length() <= 200 ? trimmed : trimmed.substring(0, 200);
    }

    private boolean containsAny(String text, String... words) {
        for (String word : words) {
            if (text.contains(word.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private TicketProcessEventResponse toEventResponse(TicketProcessEvent event) {
        TicketProcessEventResponse response = new TicketProcessEventResponse();
        response.setId(event.getId());
        response.setTicketId(event.getTicketId());
        response.setTicketNo(event.getTicketNo());
        response.setEventType(event.getEventType());
        response.setTitle(event.getTitle());
        response.setContent(event.getContent());
        response.setExtraJson(event.getExtraJson());
        response.setOperatorId(event.getOperatorId());
        response.setOperatorName(event.getOperatorName());
        response.setCreateTime(toLocalDateTime(event.getCreateTime()));
        return response;
    }

    private LocalDateTime toLocalDateTime(Date date) {
        return date == null ? null : date.toInstant().atZone(ZoneId.systemDefault()).toLocalDateTime();
    }

    private String firstNonBlank(String... values) {
        if (values == null) {
            return null;
        }
        for (String value : values) {
            if (StringUtils.hasText(value)) {
                return value.trim();
            }
        }
        return null;
    }

    private String blankTo(String value, String fallback) {
        return StringUtils.hasText(value) ? value.trim() : fallback;
    }

    private String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private String nullToDash(String value) {
        return StringUtils.hasText(value) ? value : "-";
    }
}
