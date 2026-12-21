package org.dromara.outbound.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.dromara.call.domain.CallSession;
import org.dromara.call.mapper.CallSessionMapper;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.customer.customer.service.CustomerApplicationService;
import org.dromara.customer.form.domain.FormBusinessType;
import org.dromara.customer.form.domain.response.FormTemplateResponse;
import org.dromara.customer.form.service.DynamicFormSubmissionService;
import org.dromara.customer.form.service.FormTemplateApplicationService;
import org.dromara.customer.ticket.domain.Ticket;
import org.dromara.customer.ticket.domain.TicketStatus;
import org.dromara.customer.ticket.domain.response.TicketResponse;
import org.dromara.customer.ticket.mapper.TicketMapper;
import org.dromara.customer.ticket.service.TicketApplicationService;
import org.dromara.customer.ticket.service.TicketProcessService;
import org.dromara.customer.water.service.WaterVisitPolicyService;
import org.dromara.customer.water.support.WaterVisitSupport;
import org.dromara.outbound.domain.OutboundMember;
import org.dromara.outbound.domain.OutboundTask;
import org.dromara.outbound.domain.OutboundTaskSource;
import org.dromara.outbound.mapper.OutboundMemberMapper;
import org.dromara.outbound.mapper.OutboundTaskMapper;
import org.dromara.outbound.mapper.OutboundTaskSourceMapper;
import org.dromara.outbound.mapper.TicketCallbackPolicyMapper;
import org.dromara.outbound.mapper.TicketCallbackPolicyMapper.Policy;
import org.dromara.outbound.mapper.TicketCallbackPolicyMapper.Contact;
import org.dromara.outbound.service.OutboundBlacklistChecker;
import org.dromara.outbound.service.PhoneNumberNormalizer;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class TicketCallbackService {
    public static final String SOURCE = "TICKET_CALLBACK";
    /**
     * 回访策略可选 / 可绑定任务状态：与「自动外呼」列表可见任务对齐，不按状态拦选。
     * 真正入队时 {@link #insertMember} 会把非 RUNNING 任务拉起到运行中。
     */
    private static final Set<String> ENQUEUE_STATES = Set.of("DRAFT", "RUNNING", "PAUSED", "COMPLETED", "STOPPED");
    private static final Set<String> ACTIVE = Set.of("PENDING", "RETRY", "SCHEDULED", "CLAIMED", "DIALING");
    private final TicketApplicationService tickets;
    private final TicketProcessService ticketProcessService;
    private final TicketMapper ticketMapper;
    private final CustomerApplicationService customers;
    private final FormTemplateApplicationService templates;
    private final OutboundTaskMapper tasks;
    private final OutboundTaskSourceMapper sources;
    private final OutboundMemberMapper members;
    private final PhoneNumberNormalizer phones;
    private final OutboundBlacklistChecker blacklist;
    private final TicketCallbackPolicyMapper policies;
    private final DynamicFormSubmissionService formData;
    private final CallSessionMapper calls;
    private final WaterVisitPolicyService waterVisitPolicyService;
    private final org.springframework.context.ApplicationEventPublisher events;

    public Options options(Long ticketId) {
        TicketResponse ticket = tickets.get(ticketId);
        Policy policy = policy(ticket.getTemplateId());
        Contact contact = policies.contact(TenantHelper.getTenantId(), ticketId);
        return new Options(candidates(ticket), eligibleTasks(),
            automaticPhones(ticket.getTemplateId(), ticket.getSourceCallId(), ticket.getCallerNumber(), ticket.getFormData(), policy),
            contact == null ? null : contact.phone(), modeOf(policy), allowsInboundCaller(policy));
    }

    public CallbackMode mode(Long ticketId) {
        return new CallbackMode(modeOf(policy(tickets.get(ticketId).getTemplateId())));
    }

    public List<History> history(Long ticketId) {
        tickets.get(ticketId);
        return members.selectList(callbacks(ticketId).orderByDesc(OutboundMember::getId).last("LIMIT 100"))
            .stream().map(member -> new History(member.getId().toString(), member.getPhoneNumber(), member.getStatus(),
                member.getResultCode(), member.getBusinessCallId(), member.getAttemptCount(),
                member.getBlockedReason() != null ? member.getBlockedReason()
                    : member.getResultRemark() != null ? member.getResultRemark() : member.getCompletionReason(),
                member.getCreateTime() == null ? null : member.getCreateTime().toInstant().toString(),
                member.getCallbackPolicyRevision() != null)).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public Long enqueue(Long ticketId, Request request) {
        TicketResponse readable = tickets.get(ticketId);
        Ticket ticket = lockTicket(ticketId);
        if (ticket == null) throw new ServiceException("工单不存在");
        // 业务：先回访、回访完成后再办结，不要求工单已办结
        Policy policy = policy(ticket.getTemplateId());
        if (policy != null && "OFF".equals(policy.mode())) throw new ServiceException("该工单模板已关闭回访");
        if (!request.confirmed()) throw new ServiceException("请先确认该号码可用于本工单回访");
        String phone = phones.normalize(request.phone());
        if (candidates(readable).stream().noneMatch(item -> item.phone().equals(phone))) {
            throw new ServiceException("该号码不在当前工单的可选号码中，请刷新后重试");
        }
        // 已回访/进行中：静默幂等返回，不向前端抛错
        OutboundMember inFlight = findInFlightCallback(ticketId);
        if (inFlight != null) {
            return inFlight.getId();
        }
        OutboundMember samePhone = findSamePhoneCallback(ticketId, phone);
        if (samePhone != null) {
            return samePhone.getId();
        }
        OutboundTask task = lockTask(request.taskId());
        if (task == null) {
            throw new ServiceException("请选择专用 AI 自动外呼任务（智能体外呼且已绑定回访流程）");
        }
        if (blacklist.check(task.getId(), phone) != null) throw new ServiceException("号码命中外呼黑名单，未发起回访");
        return insertMember(ticket, task, phone, null, null, false);
    }

    public PolicySettings settings(Long templateId) {
        requireTicketTemplate(templateId);
        Policy policy = policy(templateId);
        return new PolicySettings(modeOf(policy),
            policy == null || policy.taskId() == null ? null : policy.taskId().toString(),
            policy == null ? 30 : policy.delayMinutes(), policy == null ? 1440 : policy.expiryMinutes(),
            allowsInboundCaller(policy), eligibleTasks());
    }

    @Transactional(rollbackFor = Exception.class)
    public void savePolicy(Long templateId, PolicyRequest request) {
        FormTemplateResponse template = requireTicketTemplate(templateId);
        if (request.expiryMinutes() <= request.delayMinutes()) throw new ServiceException("有效期必须大于办结后的等待时间");
        String mode = normalizePolicyMode(request.mode());
        boolean automatic = isAutoEnqueueMode(mode);
        boolean needsTask = needsOutboundTask(mode);
        Long taskId = needsTask ? request.taskId() : null;
        if (automatic && !Boolean.TRUE.equals(template.getEnabled())) {
            throw new ServiceException("工单模板未启用");
        }
        if (needsTask) {
            if (taskId == null || lockTask(taskId) == null) {
                throw new ServiceException("请选择专用 AI 自动外呼任务");
            }
        }
        Policy current = policy(templateId);
        boolean allowInboundCaller = automatic && (request.allowInboundCaller() == null
            ? allowsInboundCaller(current) : request.allowInboundCaller());
        if (current != null && current.mode().equals(mode) && Objects.equals(current.taskId(), taskId)
            && current.delayMinutes() == request.delayMinutes() && current.expiryMinutes() == request.expiryMinutes()
            && current.allowInboundCaller() == allowInboundCaller) return;
        policies.savePolicy(TenantHelper.getTenantId(), templateId, new Policy(mode, taskId,
            request.delayMinutes(), request.expiryMinutes(), UUID.randomUUID().toString(), LocalDateTime.now(), allowInboundCaller));
    }

    /** OFF | MANUAL | AUTO | BOTH；旧 MANUAL/AUTO 仍可读，新配置统一写 BOTH。 */
    private static String normalizePolicyMode(String mode) {
        String value = mode == null ? "" : mode.trim().toUpperCase();
        return switch (value) {
            case "OFF", "MANUAL", "AUTO", "BOTH" -> value;
            default -> "BOTH";
        };
    }

    private static boolean isAutoEnqueueMode(String mode) {
        return "AUTO".equals(mode) || "BOTH".equals(mode);
    }

    private static boolean needsOutboundTask(String mode) {
        return "MANUAL".equals(mode) || "AUTO".equals(mode) || "BOTH".equals(mode);
    }

    private FormTemplateResponse requireTicketTemplate(Long templateId) {
        FormTemplateResponse template = templates.get(templateId);
        if (template.getBusinessType() != FormBusinessType.TICKET) {
            throw new ServiceException("只有工单模板可以配置回访策略");
        }
        return template;
    }

    private String modeOf(Policy policy) {
        return policy == null ? "MANUAL" : policy.mode();
    }

    @Transactional(rollbackFor = Exception.class)
    public void confirmContact(Long ticketId, ContactRequest request) {
        tickets.get(ticketId);
        Ticket ticket = lockTicket(ticketId);
        if (ticket == null) throw new ServiceException("工单不存在");
        String tenant = TenantHelper.getTenantId();
        if (!Boolean.TRUE.equals(request.confirmed())) {
            policies.revokeContact(tenant, ticketId);
            return;
        }
        String phone = phones.normalize(request.phone());
        if (!isAutomaticPhone(ticket, phone, policy(ticket.getTemplateId()))) {
            throw new ServiceException("该号码不在当前自动回访策略允许的范围内，请刷新后重试");
        }
        Contact current = policies.contact(tenant, ticketId);
        if (current == null || !current.phone().equals(phone)) {
            policies.saveContact(tenant, ticketId, new Contact(phone, UUID.randomUUID().toString()));
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void enqueueAutomatic(Long ticketId, LocalDateTime now) {
        Ticket ticket = lockTicket(ticketId);
        // 简易自动回访：不按工单状态/回访方式卡入队，只看办结时间窗 + 已登记号码
        if (ticket == null || ticket.getResolvedAt() == null) return;
        // 已成功回访的不再自动入队，避免把状态盖回待回访
        if (isVisitCompletedSuccessfully(ticket, null)) return;
        LocalDateTime cycle = cycle(ticket);
        Policy policy = policy(ticket.getTemplateId());
        if (policy == null || !isAutoEnqueueMode(policy.mode()) || cycle == null || !cycle.isAfter(policy.enabledSince())
            || now.isBefore(cycle.plusMinutes(policy.delayMinutes())) || !now.isBefore(cycle.plusMinutes(policy.expiryMinutes()))
            || existingCallback(ticketId, cycle)) return;
        Contact contact = policies.contact(TenantHelper.getTenantId(), ticketId);
        if (contact == null) return;
        if (!isAutomaticPhone(ticket, contact.phone(), policy) && !isConsultationAiPhone(ticket, contact.phone())) {
            policies.revokeContact(TenantHelper.getTenantId(), ticketId);
            return;
        }
        OutboundTask task = lockTask(policy.taskId());
        if (task == null) return;
        insertMember(ticket, task, contact.phone(), policy, contact, blacklist.check(task.getId(), contact.phone()) != null);
    }

    /**
     * 简易单：仅登记回访号码，交由调度按「办结后等待/有效期」入队（不再即时入队）。
     */
    @Transactional(rollbackFor = Exception.class)
    public void armSimpleAiCallback(Long ticketId) {
        armAiVisitCallback(ticketId, true);
    }

    /**
     * 智能体回访：正式单即时入队；简易/反馈单只登记号码，等调度扫单入队。
     *
     * @param soft 为 true 时缺号码/任务仅跳过，不抛错
     */
    @Transactional(rollbackFor = Exception.class)
    public void armAiVisitCallback(Long ticketId, boolean soft) {
        Ticket ticket = lockTicket(ticketId);
        if (ticket == null) {
            if (soft) return;
            throw new ServiceException("工单不存在");
        }
        // 简易单开了自动回访但创建时落成「暂不回访」：这里补成智能体，便于已办结单补登
        promoteSimpleAutoVisitIfNeeded(ticket);
        if (!"AI".equalsIgnoreCase(blankTo(ticket.getVisitMode(), "NONE"))) {
            return;
        }
        // 已成功回访：自动备号/入队不再改回「待回访」
        if (soft && isVisitCompletedSuccessfully(ticket, null)) {
            return;
        }
        // 简易/反馈：办结事件(soft)只备号，等调度扫单；坐席点「继续回访」(非 soft)才即时重入队
        if (isConsultationTicket(ticket) && soft) {
            prepareScheduledCallback(ticket, soft);
            return;
        }
        String phone = pickArmPhone(ticket);
        if (!phones.isValid(phone)) {
            if (soft) return;
            throw new ServiceException("无有效回访号码，无法自动回访");
        }
        String tenant = TenantHelper.getTenantId();
        Contact current = policies.contact(tenant, ticketId);
        if (current == null || !phone.equals(current.phone())) {
            policies.saveContact(tenant, ticketId, new Contact(phone, UUID.randomUUID().toString()));
        }
        // 已回访/进行中：直接过滤，不抛错、不插新名单
        if (findInFlightCallback(ticketId) != null || existingCallback(ticketId, cycle(ticket))) {
            return;
        }
        OutboundMember samePhone = findSamePhoneCallback(ticketId, phone);
        if (samePhone != null) {
            // 已成功回访过：静默跳过
            if (alreadyVisitedSuccessfully(ticket, samePhone)) {
                return;
            }
            // 自动入队不重呼；继续回访仅在失败时复用原名单
            if (soft) {
                return;
            }
            Policy policy = policy(ticket.getTemplateId());
            OutboundTask task = resolveCallbackTask(policy, soft);
            if (task == null) {
                return;
            }
            requeueSamePhoneCallback(samePhone, task, ticket);
            return;
        }
        Policy policy = policy(ticket.getTemplateId());
        OutboundTask task = resolveCallbackTask(policy, soft);
        if (task == null) {
            return;
        }
        insertMember(ticket, task, phone, null, null, blacklist.check(task.getId(), phone) != null);
    }

    /**
     * 调度纠偏：开关开启时，修正近期简易单的回访方式；
     * 已办结且仍在有效期内的才登记号码入队。不把多天前的待处理单强行办结回访。
     */
    @Transactional(rollbackFor = Exception.class)
    public int reconcileSimpleAutoCallbacks(LocalDateTime now) {
        if (!waterVisitPolicyService.simpleDefaultCallback()) {
            return 0;
        }
        int reconcileDays = waterVisitPolicyService.simpleReconcileDays();
        java.util.Date createdAfter = java.util.Date.from(
            now.minusDays(reconcileDays).atZone(ZoneId.systemDefault()).toInstant());
        // 纠偏：已采到满意度但仍显示待回访/回访中 → 恢复为已回访
        int repaired = ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
            .eq(Ticket::getVisitMode, "AI")
            .in(Ticket::getVisitStatus, "PENDING", "IN_PROGRESS")
            .isNotNull(Ticket::getAiSatisfaction)
            .ne(Ticket::getAiSatisfaction, "")
            .ge(Ticket::getCreateTime, createdAfter)
            .set(Ticket::getVisitStatus, "DONE"));
        List<Ticket> tickets = ticketMapper.selectList(new LambdaQueryWrapper<Ticket>()
            .and(w -> w.in(Ticket::getTicketKind, "simple", "feedback")
                .or()
                .isNull(Ticket::getTicketKind)
                .or()
                .eq(Ticket::getTicketKind, ""))
            .and(w -> w.in(Ticket::getTicketStatus, TicketStatus.OPEN, TicketStatus.PROCESSING)
                .or().isNull(Ticket::getVisitMode)
                .or().eq(Ticket::getVisitMode, "")
                .or().eq(Ticket::getVisitMode, "NONE")
                .or().eq(Ticket::getVisitMode, "none")
                .or(q -> q.eq(Ticket::getVisitMode, "AI")
                    .and(s -> s.isNull(Ticket::getVisitStatus)
                        .or().eq(Ticket::getVisitStatus, "")
                        .or().eq(Ticket::getVisitStatus, "NONE")
                        .or().eq(Ticket::getVisitStatus, "none")))
                .or().isNull(Ticket::getResolvedAt))
            .in(Ticket::getTicketStatus, TicketStatus.OPEN, TicketStatus.PROCESSING, TicketStatus.RESOLVED, TicketStatus.CLOSED)
            .ge(Ticket::getCreateTime, createdAfter)
            .orderByDesc(Ticket::getId)
            .last("LIMIT 200"));
        int fixed = 0;
        for (Ticket row : tickets) {
            if (row == null || "formal".equalsIgnoreCase(blankTo(row.getTicketKind(), ""))) {
                continue;
            }
            Ticket ticket = lockTicket(row.getId());
            if (ticket == null || "formal".equalsIgnoreCase(blankTo(ticket.getTicketKind(), ""))) {
                continue;
            }
            boolean changed = false;
            if (WaterVisitSupport.isVisitUnset(ticket.getVisitMode())) {
                promoteSimpleAutoVisitIfNeeded(ticket);
                changed = "AI".equalsIgnoreCase(blankTo(ticket.getVisitMode(), "NONE"));
            } else if ("AI".equalsIgnoreCase(blankTo(ticket.getVisitMode(), "NONE"))) {
                String vs = blankTo(ticket.getVisitStatus(), "NONE").toUpperCase();
                if (("NONE".equals(vs) || vs.isBlank()) && !isVisitCompletedSuccessfully(ticket, null)) {
                    ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
                        .eq(Ticket::getId, ticket.getId())
                        .set(Ticket::getVisitStatus, "PENDING"));
                    ticket.setVisitStatus("PENDING");
                    changed = true;
                }
            } else if (!"AI".equalsIgnoreCase(blankTo(ticket.getVisitMode(), "NONE"))) {
                continue;
            }
            if (!"AI".equalsIgnoreCase(blankTo(ticket.getVisitMode(), "NONE"))) {
                continue;
            }
            // 已成功回访：只计纠偏，不再自动办结/备号改回待回访
            if (isVisitCompletedSuccessfully(ticket, null)) {
                if (changed) {
                    fixed++;
                }
                continue;
            }
            // 未办结：仅配置窗口内创建的单才自动办结
            if (!resolved(ticket.getTicketStatus()) || ticket.getResolvedAt() == null) {
                if (!isRecentTicketForAutoResolve(ticket, now, reconcileDays)) {
                    if (changed) {
                        fixed++;
                    }
                    continue;
                }
                java.util.Date resolvedAt = ticket.getResolvedAt() != null
                    ? ticket.getResolvedAt()
                    : java.util.Date.from(now.atZone(ZoneId.systemDefault()).toInstant());
                ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
                    .eq(Ticket::getId, ticket.getId())
                    .set(Ticket::getTicketStatus, TicketStatus.RESOLVED)
                    .set(Ticket::getResolvedAt, resolvedAt)
                    .set(Ticket::getVisitMode, "AI")
                    .set(Ticket::getVisitStatus, "PENDING"));
                ticket.setTicketStatus(TicketStatus.RESOLVED);
                ticket.setResolvedAt(resolvedAt);
                events.publishEvent(new org.dromara.customer.ticket.event.TicketSampleRequested(ticket.getTenantId(), ticket.getId()));
                ticket.setVisitMode("AI");
                ticket.setVisitStatus("PENDING");
                changed = true;
            }
            if (!changed) {
                continue;
            }
            fixed++;
            if (!resolved(ticket.getTicketStatus()) || ticket.getResolvedAt() == null) {
                continue;
            }
            Policy policy = policy(ticket.getTemplateId());
            LocalDateTime cycle = cycle(ticket);
            if (policy == null || cycle == null
                || now.isBefore(cycle.plusMinutes(policy.delayMinutes()))
                || !now.isBefore(cycle.plusMinutes(policy.expiryMinutes()))) {
                continue;
            }
            try {
                prepareScheduledCallback(ticket, true);
            } catch (RuntimeException ignored) {
                // 无号码时先改状态，号码补齐后由 dueTickets 入队
            }
        }
        return fixed + Math.max(repaired, 0);
    }

    private boolean isRecentTicketForAutoResolve(Ticket ticket, LocalDateTime now, int reconcileDays) {
        if (ticket.getCreateTime() == null) {
            return false;
        }
        LocalDateTime created = LocalDateTime.ofInstant(ticket.getCreateTime().toInstant(), ZoneId.systemDefault());
        return !created.isBefore(now.minusDays(Math.max(1, reconcileDays)));
    }

    /** 策略已开简易自动回访时，把简易单「暂不回访」提升为智能体待回访 */
    private void promoteSimpleAutoVisitIfNeeded(Ticket ticket) {
        if (ticket == null || "formal".equalsIgnoreCase(blankTo(ticket.getTicketKind(), ""))) {
            return;
        }
        if (!WaterVisitSupport.isVisitUnset(ticket.getVisitMode())) {
            return;
        }
        if (!waterVisitPolicyService.simpleDefaultCallback()) {
            return;
        }
        // 已采到满意度则升为已回访，避免「待回访」盖住成功结果
        String nextStatus = StringUtils.hasText(ticket.getAiSatisfaction()) ? "DONE" : "PENDING";
        LambdaUpdateWrapper<Ticket> update = new LambdaUpdateWrapper<Ticket>()
            .eq(Ticket::getId, ticket.getId())
            .set(Ticket::getVisitMode, "AI")
            .set(Ticket::getVisitStatus, nextStatus);
        if (!StringUtils.hasText(ticket.getTicketKind())) {
            update.set(Ticket::getTicketKind, "simple");
            ticket.setTicketKind("simple");
        }
        ticketMapper.update(null, update);
        ticket.setVisitMode("AI");
        ticket.setVisitStatus(nextStatus);
    }

    /** 简易自动回访：登记号码 + 待回访，真正入队交给调度轮询。 */
    private void prepareScheduledCallback(Ticket ticket, boolean soft) {
        String phone = pickArmPhone(ticket);
        if (!phones.isValid(phone)) {
            if (soft) return;
            throw new ServiceException("无有效回访号码，无法自动回访");
        }
        String tenant = TenantHelper.getTenantId();
        Contact current = policies.contact(tenant, ticket.getId());
        if (current == null || !phone.equals(current.phone())) {
            policies.saveContact(tenant, ticket.getId(), new Contact(phone, UUID.randomUUID().toString()));
        }
        // 已成功回访只保号码，绝不把状态改回待回访
        if (isVisitCompletedSuccessfully(ticket, null)) {
            return;
        }
        ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
            .eq(Ticket::getId, ticket.getId())
            .set(Ticket::getVisitMode, "AI")
            .set(Ticket::getVisitStatus, "PENDING"));
    }

    private OutboundTask resolveCallbackTask(Policy policy, boolean soft) {
        OutboundTask task = null;
        if (policy != null && policy.taskId() != null) {
            task = lockTask(policy.taskId());
            if (task == null) {
                if (soft) return null;
                throw new ServiceException("回访策略绑定的外呼任务不可用，请在回访策略中重新选择");
            }
            return task;
        }
        OutboundTask candidate = firstEligibleTask();
        task = candidate == null ? null : lockTask(candidate.getId());
        if (task == null) {
            if (soft) return null;
            throw new ServiceException("未配置可用的智能体外呼任务，请先在回访策略中绑定外呼任务");
        }
        return task;
    }

    /** 同工单同号失败后继续回访：重置名单为待拨，不新增重复行；已成功回访则跳过 */
    private void requeueSamePhoneCallback(OutboundMember member, OutboundTask task, Ticket ticket) {
        if (isVisitCompletedSuccessfully(ticket, member)) {
            return;
        }
        members.update(null, new LambdaUpdateWrapper<OutboundMember>()
            .eq(OutboundMember::getId, member.getId())
            .set(OutboundMember::getTaskId, task.getId())
            .set(OutboundMember::getStatus, "PENDING")
            .set(OutboundMember::getResultCode, null)
            .set(OutboundMember::getResultRemark, null)
            .set(OutboundMember::getCompletionReason, null)
            .set(OutboundMember::getCompletedAt, null)
            .set(OutboundMember::getBusinessCallId, null)
            .set(OutboundMember::getNextFollowUpAt, null)
            .set(OutboundMember::getScheduleKey, null)
            .set(OutboundMember::getScheduledAt, null)
            .set(OutboundMember::getLeaseExpiresAt, null)
            .set(OutboundMember::getCallbackResolvedAt, cycle(ticket)));
        ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
            .eq(Ticket::getId, ticket.getId())
            .set(Ticket::getVisitMode, "AI")
            .set(Ticket::getVisitStatus, "PENDING"));
        if (!"RUNNING".equals(task.getStatus())) {
            tasks.update(null, new LambdaUpdateWrapper<OutboundTask>().eq(OutboundTask::getId, task.getId())
                .set(OutboundTask::getStatus, "RUNNING")
                .set(task.getExecutionStartedAt() == null, OutboundTask::getExecutionStartedAt, LocalDateTime.now()));
        }
    }

    /** 优先表单回访电话，其次客户/来电等候选号码。 */
    private String pickArmPhone(Ticket ticket) {
        String fallback = phones.normalize(ticket == null ? null : ticket.getCallerNumber());
        TicketResponse readable;
        try {
            readable = tickets.get(ticket.getId());
        } catch (RuntimeException ignored) {
            return fallback;
        }
        List<PhoneOption> options = candidates(readable);
        for (PhoneOption item : options) {
            if (item.source() != null && item.source().contains("回访")) {
                return item.phone();
            }
        }
        if (!options.isEmpty()) {
            return options.get(0).phone();
        }
        String fromReadable = phones.normalize(readable.getCallerNumber());
        return phones.isValid(fromReadable) ? fromReadable : fallback;
    }

    private boolean isSimpleTicket(Ticket ticket) {
        return "simple".equalsIgnoreCase(blankTo(ticket.getTicketKind(), "simple"));
    }

    private boolean isConsultationTicket(Ticket ticket) {
        String kind = blankTo(ticket.getTicketKind(), "simple").toLowerCase();
        return "simple".equals(kind) || "feedback".equals(kind);
    }

    /** 智能体外呼开始拨打：回访中 */
    public void markVisitInProgress(OutboundMember member) {
        Long ticketId = ticketIdOf(member);
        if (ticketId == null) {
            return;
        }
        ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
            .eq(Ticket::getId, ticketId)
            .set(Ticket::getVisitMode, "AI")
            .set(Ticket::getVisitStatus, "IN_PROGRESS"));
        try {
            ticketProcessService.recordAiCallback(ticketId, "IN_PROGRESS", null, null, null);
        } catch (Exception ignored) {
            // 过程事件失败不影响外呼主流程
        }
    }

    /**
     * 按外呼结果码判定回访终态：
     * DONE=采到有效评价；FAILED=未接通/呼叫失败等；INCOMPLETE=已接通但未采到评价。
     */
    public static String resolveVisitFinishStatus(String resultCode) {
        if (org.dromara.ai.workflow.AiWorkflowTicketCallbackResults.contains(resultCode)) {
            return "DONE";
        }
        String code = resultCode == null ? "" : resultCode.trim().toUpperCase();
        return switch (code) {
            case "NO_ANSWER", "BUSY", "FAILED", "WORKFLOW_FAILED", "DO_NOT_CALL" -> "FAILED";
            case "CONNECTED", "NO_INPUT", "ASR_UNRECOGNIZED", "PENDING_REVIEW", "OTHER" -> "INCOMPLETE";
            default -> code.isEmpty() ? "FAILED" : "INCOMPLETE";
        };
    }

    /** 智能体外呼结束：回写满意度并完成/失败/未完成回访状态 */
    public void markVisitFinished(OutboundMember member, String resultCode) {
        Long ticketId = ticketIdOf(member);
        if (ticketId == null) {
            return;
        }
        String visitStatus = resolveVisitFinishStatus(resultCode);
        String satisfaction = mapTicketSatisfaction(resultCode);
        String resultLabel = resultLabelOf(resultCode);
        String opinion = resultLabel != null && !resultLabel.equalsIgnoreCase(String.valueOf(resultCode).trim())
            ? resultLabel
            : null;
        LambdaUpdateWrapper<Ticket> update = new LambdaUpdateWrapper<Ticket>()
            .eq(Ticket::getId, ticketId)
            .set(Ticket::getVisitMode, "AI")
            .set(Ticket::getVisitStatus, visitStatus);
        if (satisfaction != null) {
            update.set(Ticket::getAiSatisfaction, satisfaction);
        }
        if (opinion != null) {
            update.set(Ticket::getAiCustomerOpinion, opinion);
        }
        ticketMapper.update(null, update);
        try {
            ticketProcessService.recordAiCallback(
                ticketId,
                visitStatus,
                satisfaction,
                opinion,
                resultLabel);
        } catch (Exception ignored) {
            // 过程事件/二级同步失败不影响外呼主流程
        }
    }

    private String resultLabelOf(String resultCode) {
        if (resultCode == null || resultCode.isBlank()) {
            return null;
        }
        String code = resultCode.trim().toUpperCase();
        String ticketLabel = org.dromara.ai.workflow.AiWorkflowTicketCallbackResults.label(code);
        if (!ticketLabel.equals(code)) {
            return ticketLabel;
        }
        return switch (code) {
            case "CONNECTED" -> "已接通，未记录评价";
            case "NO_ANSWER" -> "未接通";
            case "BUSY" -> "忙线";
            case "DO_NOT_CALL" -> "拒绝联系";
            case "FAILED" -> "呼叫失败";
            case "WORKFLOW_FAILED" -> "流程失败";
            case "NO_INPUT" -> "无回答";
            case "ASR_UNRECOGNIZED" -> "未识别";
            case "PENDING_REVIEW" -> "待确认";
            case "OTHER" -> "其他结果";
            default -> resultCode.trim();
        };
    }

    private Long ticketIdOf(OutboundMember member) {
        if (member == null || !SOURCE.equals(member.getSourceType()) || member.getSourceId() == null) {
            return null;
        }
        return member.getSourceId();
    }

    private String mapTicketSatisfaction(String resultCode) {
        if (resultCode == null) {
            return null;
        }
        return switch (resultCode) {
            case "TICKET_SATISFIED" -> "满意";
            case "TICKET_ACCEPTABLE" -> "一般";
            case "TICKET_DISSATISFIED", "TICKET_UNRESOLVED" -> "不满意";
            case "TICKET_DECLINED", "TICKET_UNCLEAR" -> "未知";
            default -> null;
        };
    }

    private boolean isConsultationAiPhone(Ticket ticket, String phone) {
        return isConsultationTicket(ticket)
            && "AI".equalsIgnoreCase(blankTo(ticket.getVisitMode(), "NONE"))
            && phones.isValid(phone)
            && phone.equals(phones.normalize(ticket.getCallerNumber()));
    }

    private OutboundTask firstEligibleTask() {
        return tasks.selectList(taskQuery().orderByDesc(OutboundTask::getId).last("LIMIT 20")).stream()
            .filter(task -> canUseTask(task.getId()))
            .findFirst()
            .orElse(null);
    }

    private String blankTo(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    public String automaticStopReason(OutboundMember member, LocalDateTime now) {
        if (member.getCallbackPolicyRevision() == null) return null;
        Ticket ticket = ticketMapper.selectById(member.getSourceId());
        if (ticket == null || !resolved(ticket.getTicketStatus()) || !Objects.equals(cycle(ticket), member.getCallbackResolvedAt())) {
            return "工单不再处于本次办结状态";
        }
        Policy policy = policy(ticket.getTemplateId());
        if (policy == null || !isAutoEnqueueMode(policy.mode()) || !member.getCallbackPolicyRevision().equals(policy.revision())) {
            return "自动回访策略已调整或关闭";
        }
        if (!now.isBefore(member.getCallbackResolvedAt().plusMinutes(policy.expiryMinutes()))) return "自动回访已过有效期";
        Contact contact = policies.contact(TenantHelper.getTenantId(), ticket.getId());
        if (contact == null || !contact.revision().equals(member.getCallbackContactRevision())
            || !contact.phone().equals(member.getPhoneNumber()) || !isAutomaticPhone(ticket, contact.phone(), policy)) {
            return "回访号码确认已撤销或号码已变更";
        }
        return null;
    }

    private Long insertMember(Ticket ticket, OutboundTask task, String phone, Policy policy, Contact contact, boolean blocked) {
        OutboundMember member = new OutboundMember();
        member.setTaskId(task.getId());
        // 唯一键看 active_callback_ticket_id（工单），不走 active_customer；
        // customer_id 可空：有档案则带上，无档案保持 null（需库字段允许 NULL）
        member.setCustomerId(ticket.getCustomerId());
        member.setCustomerName(ticket.getTicketNo());
        member.setPhoneNumber(phone);
        member.setPhoneLabel("工单 " + ticket.getTicketNo());
        member.setSourceType(SOURCE);
        member.setSourceId(ticket.getId());
        member.setCallbackResolvedAt(cycle(ticket));
        member.setStatus(blocked ? "SKIPPED" : "PENDING");
        if (policy != null) {
            member.setCallbackPolicyRevision(policy.revision());
            member.setCallbackContactRevision(contact.revision());
        }
        if (blocked) {
            member.setCompletionReason("号码命中外呼黑名单，未发起回访");
            member.setCompletedAt(LocalDateTime.now());
        }
        member.setAttemptCount(0);
        try {
            members.insert(member);
        } catch (DuplicateKeyException duplicate) {
            // 同工单已有名单（含回访失败后再入队）：复用原行
            OutboundMember existing = findSamePhoneCallback(ticket.getId(), phone);
            if (existing == null) {
                existing = members.selectOne(callbacks(ticket.getId())
                    .eq(OutboundMember::getTaskId, task.getId())
                    .orderByDesc(OutboundMember::getId)
                    .last("LIMIT 1 FOR UPDATE"));
            }
            if (existing == null) {
                existing = members.selectOne(new LambdaQueryWrapper<OutboundMember>()
                    .eq(OutboundMember::getTaskId, task.getId())
                    .eq(OutboundMember::getPhoneNumber, phone)
                    .eq(OutboundMember::getSourceType, SOURCE)
                    .eq(OutboundMember::getSourceId, ticket.getId())
                    .orderByDesc(OutboundMember::getId)
                    .last("LIMIT 1 FOR UPDATE"));
            }
            if (existing == null) {
                throw duplicate;
            }
            requeueSamePhoneCallback(existing, task, ticket);
            return existing.getId();
        }
        // 同步工单回访状态；已成功回访的不覆盖为待回访
        if (!isVisitCompletedSuccessfully(ticket, null)) {
            ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
                .eq(Ticket::getId, ticket.getId())
                .set(Ticket::getVisitMode, ticket.getVisitMode() == null || ticket.getVisitMode().isBlank() ? "AI" : ticket.getVisitMode())
                .set(Ticket::getVisitStatus, blocked ? "FAILED" : "PENDING"));
        }
        if (!blocked && !"RUNNING".equals(task.getStatus())) {
            tasks.update(null, new LambdaUpdateWrapper<OutboundTask>().eq(OutboundTask::getId, task.getId())
                .set(OutboundTask::getStatus, "RUNNING")
                .set(task.getExecutionStartedAt() == null, OutboundTask::getExecutionStartedAt, LocalDateTime.now()));
        }
        return member.getId();
    }

    private List<PhoneOption> candidates(TicketResponse ticket) {
        Map<String, PhoneOption> result = new LinkedHashMap<>();
        formPhones(ticket.getTemplateId(), ticket.getFormData()).forEach(item -> result.put(item.phone(), item));
        if (ticket.getCustomerId() != null) {
            try {
                addPhone(result, customers.get(ticket.getCustomerId()).getPrimaryPhone(), "客户主号码");
            } catch (ServiceException ignored) {
                // Ticket visibility does not grant access to the customer profile.
            }
        }
        addPhone(result, ticket.getCallerNumber(), "原通话号码，可能是代报人");
        return List.copyOf(result.values());
    }

    private List<PhoneOption> formPhones(Long templateId, Map<String, Object> values) {
        return templateId == null || values == null || values.isEmpty()
            ? List.of() : formPhones(templates.get(templateId), values);
    }

    private List<PhoneOption> formPhones(FormTemplateResponse template, Map<String, Object> values) {
        Map<String, PhoneOption> result = new LinkedHashMap<>();
        if (values != null && !values.isEmpty()) {
            template.getFields().stream().filter(field -> Boolean.TRUE.equals(field.getEnabled()))
                .filter(this::isPhoneLikeField)
                .forEach(field -> {
                    Object value = values.get(field.getFieldCode());
                    if (value != null) addPhone(result, String.valueOf(value), "工单：" + field.getFieldName());
                });
        }
        return List.copyOf(result.values());
    }

    /** 回访电话/联系电话/手机号等表单字段 */
    private boolean isPhoneLikeField(FormTemplateResponse.FieldResponse field) {
        String name = blankTo(field.getFieldName(), "");
        if (name.contains("回访") && (name.contains("电话") || name.contains("手机"))) {
            return true;
        }
        return "联系电话".equals(name) || "联系人电话".equals(name)
            || "手机号".equals(name) || "手机号码".equals(name) || "客户电话".equals(name)
            || "电话".equals(name);
    }

    private List<PhoneOption> automaticPhones(Long templateId, String sourceCallId, String ticketCaller,
                                               Map<String, Object> values, Policy policy) {
        if (templateId == null || !isAutoEnqueueMode(modeOf(policy))) return List.of();
        FormTemplateResponse template = templates.get(templateId);
        if (!Boolean.TRUE.equals(template.getEnabled()) || template.getBusinessType() != FormBusinessType.TICKET) return List.of();
        List<PhoneOption> formOptions = formPhones(template, values);
        if (!allowsInboundCaller(policy) || sourceCallId == null || sourceCallId.isBlank()) return formOptions;
        String normalizedCaller = phones.normalize(ticketCaller);
        if (!phones.isValid(normalizedCaller) || formOptions.stream().anyMatch(item -> item.phone().equals(normalizedCaller))) {
            return formOptions;
        }
        CallSession call = calls.selectOne(new LambdaQueryWrapper<CallSession>()
            .select(CallSession::getDirection, CallSession::getCallerNumber)
            .eq(CallSession::getBusinessCallId, sourceCallId));
        if (call == null || !"INBOUND".equals(call.getDirection())
            || !normalizedCaller.equals(phones.normalize(call.getCallerNumber()))) return formOptions;
        var options = new ArrayList<>(formOptions);
        options.add(new PhoneOption(normalizedCaller, "原来电号码，可能是代报人"));
        return List.copyOf(options);
    }

    private boolean allowsInboundCaller(Policy policy) {
        return policy != null && isAutoEnqueueMode(policy.mode()) && policy.allowInboundCaller();
    }

    private boolean isAutomaticPhone(Ticket ticket, String phone, Policy policy) {
        if (ticket.getTemplateId() == null || !isAutoEnqueueMode(modeOf(policy)) || !phones.isValid(phone)) return false;
        try {
            return automaticPhones(ticket.getTemplateId(), ticket.getSourceCallId(), ticket.getCallerNumber(),
                formData.getFormData(FormBusinessType.TICKET, ticket.getId()), policy)
                .stream().anyMatch(item -> item.phone().equals(phone));
        } catch (ServiceException ignored) {
            return false;
        }
    }

    private List<TaskOption> eligibleTasks() {
        return tasks.selectList(taskQuery().orderByDesc(OutboundTask::getId)).stream().filter(task -> canUseTask(task.getId()))
            .map(task -> new TaskOption(task.getId().toString(), task.getTaskName(), task.getStatus())).toList();
    }

    private Policy policy(Long templateId) {
        return templateId == null ? null : policies.policy(TenantHelper.getTenantId(), templateId);
    }

    private Ticket lockTicket(Long ticketId) {
        return ticketMapper.selectOne(new LambdaQueryWrapper<Ticket>().eq(Ticket::getId, ticketId).last("FOR UPDATE"));
    }

    private OutboundTask lockTask(Long taskId) {
        OutboundTask task = tasks.selectOne(taskQuery().eq(OutboundTask::getId, taskId).last("FOR UPDATE"));
        return task != null && canUseTask(task.getId()) ? task : null;
    }

    private boolean existingCallback(Long ticketId, LocalDateTime cycle) {
        return members.selectOne(callbacks(ticketId).and(q -> {
            q.in(OutboundMember::getStatus, ACTIVE);
            if (cycle != null) q.or().eq(OutboundMember::getCallbackResolvedAt, cycle);
        }).last("LIMIT 1 FOR UPDATE")) != null;
    }

    private OutboundMember findInFlightCallback(Long ticketId) {
        return members.selectOne(callbacks(ticketId)
            .in(OutboundMember::getStatus, ACTIVE)
            .orderByDesc(OutboundMember::getId)
            .last("LIMIT 1 FOR UPDATE"));
    }

    /** 同工单同号已有回访名单（含已完成），用于防重复入队 */
    private OutboundMember findSamePhoneCallback(Long ticketId, String phone) {
        if (!phones.isValid(phone)) {
            return null;
        }
        return members.selectOne(callbacks(ticketId)
            .eq(OutboundMember::getPhoneNumber, phone)
            .notIn(OutboundMember::getStatus, "SKIPPED")
            .orderByDesc(OutboundMember::getId)
            .last("LIMIT 1 FOR UPDATE"));
    }

    /** 工单回访已成功结束，或名单已是工单回访结果完成 */
    private boolean alreadyVisitedSuccessfully(Ticket ticket, OutboundMember member) {
        return isVisitCompletedSuccessfully(ticket, member);
    }

    /**
     * 已成功采到回访结果：禁止再自动改回「待回访」。
     * 兼容 visit_status 被误写回 PENDING，但满意度/工单结果码仍在的情况。
     */
    private boolean isVisitCompletedSuccessfully(Ticket ticket, OutboundMember member) {
        if (ticket != null) {
            String visitStatus = blankTo(ticket.getVisitStatus(), "").toUpperCase();
            if ("DONE".equals(visitStatus)) {
                return true;
            }
            if (StringUtils.hasText(ticket.getAiSatisfaction())) {
                return true;
            }
        }
        if (member == null) {
            return false;
        }
        String code = member.getResultCode();
        return code != null && code.startsWith("TICKET_")
            && !"TICKET_UNCLEAR".equals(code)
            && "COMPLETED".equals(member.getStatus());
    }

    private LocalDateTime cycle(Ticket ticket) {
        return ticket.getResolvedAt() == null ? null : LocalDateTime.ofInstant(
            ticket.getResolvedAt().toInstant(), ZoneId.systemDefault()).truncatedTo(ChronoUnit.SECONDS);
    }

    private void addPhone(Map<String, PhoneOption> result, String raw, String source) {
        String phone = phones.normalize(raw);
        if (phones.isValid(phone)) result.putIfAbsent(phone, new PhoneOption(phone, source));
    }

    private LambdaQueryWrapper<OutboundTask> taskQuery() {
        return new LambdaQueryWrapper<OutboundTask>().eq(OutboundTask::getTaskType, "AUTO")
            .eq(OutboundTask::getDialMode, "AGENTLESS_AI").isNotNull(OutboundTask::getTargetId)
            .in(OutboundTask::getStatus, ENQUEUE_STATES);
    }

    private boolean canUseTask(Long taskId) {
        return sources.selectCount(new LambdaQueryWrapper<OutboundTaskSource>().eq(OutboundTaskSource::getTaskId, taskId)) == 0
            && members.selectCount(new LambdaQueryWrapper<OutboundMember>().eq(OutboundMember::getTaskId, taskId)
                .ne(OutboundMember::getSourceType, SOURCE)) == 0;
    }

    private LambdaQueryWrapper<OutboundMember> callbacks(Long ticketId) {
        return new LambdaQueryWrapper<OutboundMember>()
            .eq(OutboundMember::getSourceType, SOURCE).eq(OutboundMember::getSourceId, ticketId);
    }

    private void requireResolved(TicketStatus status) {
        if (!resolved(status)) throw new ServiceException("只允许回访已办结或已关闭的工单");
    }

    private boolean resolved(TicketStatus status) {
        return status == TicketStatus.RESOLVED || status == TicketStatus.CLOSED;
    }

    public record Request(@NotNull Long taskId, @NotBlank String phone, boolean confirmed) {}
    public record ContactRequest(String phone, @NotNull Boolean confirmed) {}
    public record PolicyRequest(@NotBlank @Pattern(regexp = "OFF|MANUAL|AUTO|BOTH") String mode, Long taskId,
                                @Min(0) @Max(10080) int delayMinutes, @Min(1) @Max(43200) int expiryMinutes,
                                Boolean allowInboundCaller) {}
    public record PolicySettings(String mode, String taskId, int delayMinutes, int expiryMinutes, boolean allowInboundCaller,
                                 List<TaskOption> tasks) {}
    public record CallbackMode(String mode) {}
    public record Options(List<PhoneOption> phones, List<TaskOption> tasks, List<PhoneOption> automaticPhones,
                          String confirmedPhone, String mode, boolean allowInboundCaller) {}
    public record PhoneOption(String phone, String source) {}
    public record TaskOption(String id, String name, String status) {}
    public record History(String id, String phone, String status, String resultCode, String businessCallId,
                          Integer attemptCount, String remark, String createdAt, boolean automatic) {}
}
