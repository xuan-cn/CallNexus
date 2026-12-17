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
import org.dromara.customer.ticket.domain.request.TicketProcessActionRequest;
import org.dromara.customer.ticket.domain.response.TicketProcessEventResponse;
import org.dromara.customer.ticket.domain.response.TicketResponse;
import org.dromara.customer.ticket.event.TicketAiVisitArmRequested;
import org.dromara.customer.ticket.mapper.TicketMapper;
import org.dromara.customer.ticket.mapper.TicketProcessEventMapper;
import org.dromara.customer.ticket.service.TicketApplicationService;
import org.dromara.customer.ticket.service.TicketClaimService;
import org.dromara.customer.ticket.service.TicketProcessService;
import org.dromara.customer.water.domain.WaterTicketDispatch;
import org.dromara.customer.water.domain.WaterTicketSecondaryOp;
import org.dromara.customer.water.domain.dto.WaterDtos;
import org.dromara.customer.water.mapper.WaterTicketDispatchMapper;
import org.dromara.customer.water.mapper.WaterTicketSecondaryOpMapper;
import org.dromara.customer.water.service.WaterIntegrationService;
import org.dromara.customer.water.service.WaterVisitPolicyService;
import org.dromara.customer.water.support.WaterVisitSupport;
import org.springframework.context.ApplicationEventPublisher;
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
    private final ApplicationEventPublisher eventPublisher;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TicketResponse applyAction(Long ticketId, TicketProcessActionRequest request) {
        if (request == null || !StringUtils.hasText(request.getAction())) {
            throw new ServiceException("缺少操作类型");
        }
        Ticket ticket = requireTicket(ticketId);
        ticketClaimService.assertWritable(ticket);
        String action = request.getAction().trim().toUpperCase(Locale.ROOT);
        return switch (action) {
            case "URGE" -> urge(ticket, request);
            case "RESEND" -> resend(ticket, request);
            case "TERMINATE" -> terminate(ticket, request);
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
    public List<TicketProcessEventResponse> listEvents(Long ticketId) {
        requireTicket(ticketId);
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
        assertInProgressFormal(ticket);
        String content = requireContent(request.getContent(), "请填写催办说明（用户再次来电催进度）");
        Map<String, Object> extra = secondaryExtra(request, null, null);
        appendEvent(ticket, "URGE", "催办", content, extra);
        syncDispatchFlag(ticket, "URGE", content);
        saveSecondaryOp(ticket, "URGE", request, content, null, null);
        return ticketApplicationService.get(ticket.getId());
    }

    private TicketResponse resend(Ticket ticket, TicketProcessActionRequest request) {
        assertActive(ticket);
        assertInProgressFormal(ticket);
        String content = requireContent(request.getContent(), "请填写重发说明（办理不正确，原流程保留，子表补充）");
        Map<String, Object> extra = secondaryExtra(request, null, null);
        if (StringUtils.hasText(request.getSuggestedDeptName())) {
            extra.put("suggestedDeptName", request.getSuggestedDeptName().trim());
        }
        if (StringUtils.hasText(request.getSuggestedDeptCode())) {
            extra.put("suggestedDeptCode", request.getSuggestedDeptCode().trim());
        }
        appendEvent(ticket, "RESEND", "重发", content, extra);
        syncDispatchFlag(ticket, "RESEND", content);
        saveSecondaryOp(ticket, "RESEND", request, content, null, null);
        return ticketApplicationService.get(ticket.getId());
    }

    private TicketResponse terminate(Ticket ticket, TicketProcessActionRequest request) {
        if (ticket.getTicketStatus() == TicketStatus.CLOSED) {
            throw new ServiceException("已关闭工单不可终止");
        }
        // 正式单须已推二级；同步失败整单回滚，避免只关本地
        if ("formal".equalsIgnoreCase(blankTo(ticket.getTicketKind(), "formal"))) {
            assertInProgressFormal(ticket);
        }
        String content = requireContent(request.getContent(), "请填写终止原因（需用户明确不需要再处理）");
        Map<String, Object> extra = secondaryExtra(request, null, null);
        appendEvent(ticket, "TERMINATE", "终止工单", content, extra);
        syncDispatchFlag(ticket, "TERMINATE", content);
        saveSecondaryOp(ticket, "TERMINATE", request, content, null, null);
        ticket.setTicketStatus(TicketStatus.CLOSED);
        ticket.setClosedAt(new Date());
        ticket.setProcessStatus("termination");
        ticketMapper.updateById(ticket);
        return ticketApplicationService.get(ticket.getId());
    }

    private TicketResponse follow(Ticket ticket, TicketProcessActionRequest request) {
        assertActive(ticket);
        String content = requireContent(request.getContent(), "请填写新诉求内容");
        String category = blankTo(request.getBizCategory(), ticket.getBizCategory());
        String topic = blankTo(request.getBizTopic(), ticket.getBizTopic());
        Map<String, Object> extra = secondaryExtra(request, category, topic);
        appendEvent(ticket, "FOLLOW", "跟进·新诉求", content, extra);
        // 跟进可补充主单诉求描述，不改办理环节
        if (StringUtils.hasText(request.getBizCategory())) {
            ticket.setBizCategory(request.getBizCategory().trim());
        }
        if (StringUtils.hasText(request.getBizTopic())) {
            ticket.setBizTopic(request.getBizTopic().trim());
        }
        if (StringUtils.hasText(request.getDistrict())) {
            ticket.setDistrict(request.getDistrict().trim());
        }
        if (StringUtils.hasText(request.getCallReason())) {
            ticket.setCallReason(request.getCallReason().trim());
        } else if (StringUtils.hasText(content)) {
            String prev = blankTo(ticket.getCallReason(), "");
            ticket.setCallReason(prev.isEmpty() ? content : prev + "\n【再来电诉求】" + content);
        }
        ticketMapper.updateById(ticket);
        saveSecondaryOp(ticket, "FOLLOW", request, content, category, topic);
        return ticketApplicationService.get(ticket.getId());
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

    /** 正式单需二级上报后方可回访/登记满意度；简易/反馈不限制 */
    private void assertFormalReportedForVisit(Ticket ticket) {
        if (!WaterVisitSupport.isFormalTicket(ticket)) {
            return;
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

    private TicketResponse editContent(Ticket ticket, TicketProcessActionRequest request) {
        Map<String, Object> changes = new LinkedHashMap<>();
        if (StringUtils.hasText(request.getBizCategory())) {
            changes.put("bizCategory", request.getBizCategory().trim());
            ticket.setBizCategory(request.getBizCategory().trim());
        }
        if (StringUtils.hasText(request.getBizTopic())) {
            changes.put("bizTopic", request.getBizTopic().trim());
            ticket.setBizTopic(request.getBizTopic().trim());
        }
        if (StringUtils.hasText(request.getCallReason())) {
            changes.put("callReason", request.getCallReason().trim());
            ticket.setCallReason(request.getCallReason().trim());
        }
        if (changes.isEmpty() && !StringUtils.hasText(request.getContent())) {
            throw new ServiceException("没有可修改的内容");
        }
        ticketMapper.updateById(ticket);
        String changedLabels = changes.keySet().stream().map(this::editFieldLabel).reduce((a, b) -> a + "、" + b).orElse("");
        appendEvent(ticket, "EDIT", "修改工单内容",
            firstNonBlank(request.getContent(), StringUtils.hasText(changedLabels) ? "修改字段：" + changedLabels : "修改工单内容"),
            changes);
        return ticketApplicationService.get(ticket.getId());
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
