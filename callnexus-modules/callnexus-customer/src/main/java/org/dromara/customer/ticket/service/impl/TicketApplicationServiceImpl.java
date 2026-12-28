package org.dromara.customer.ticket.service.impl;

import lombok.RequiredArgsConstructor;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.common.core.domain.dto.StartProcessDTO;
import org.dromara.common.core.enums.BusinessStatusEnum;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.WorkflowService;
import org.dromara.common.core.utils.DateUtils;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.customer.customer.domain.Customer;
import org.dromara.customer.customer.mapper.CustomerMapper;
import org.dromara.customer.form.domain.FormBusinessType;
import org.dromara.customer.form.domain.FormTemplate;
import org.dromara.customer.form.mapper.FormTemplateMapper;
import org.dromara.customer.form.service.DynamicFormSubmissionService;
import org.dromara.customer.form.service.DynamicFormQueryService;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.customer.ticket.domain.Ticket;
import org.dromara.customer.ticket.domain.TicketProcessEvent;
import org.dromara.customer.ticket.domain.TicketStatus;
import org.dromara.customer.ticket.domain.request.CreateTicketRequest;
import org.dromara.customer.ticket.domain.request.TicketCloseRequest;
import org.dromara.customer.ticket.domain.request.TicketPageQuery;
import org.dromara.customer.ticket.domain.request.UpdateTicketDeadlineRequest;
import org.dromara.customer.ticket.domain.request.UpdateTicketUrgencyRequest;
import org.dromara.customer.ticket.domain.response.TicketResponse;
import org.dromara.customer.ticket.mapper.TicketMapper;
import org.dromara.customer.ticket.mapper.TicketProcessEventMapper;
import org.dromara.customer.ticket.service.TicketApplicationService;
import org.dromara.customer.ticket.service.TicketClaimService;
import org.dromara.customer.ticket.service.TicketDeadlineService;
import org.dromara.customer.ticket.service.TicketUrgencyLevelService;
import org.dromara.customer.ticket.support.GovTicketSourceFilter;
import org.dromara.customer.ticket.support.InternalTicketDeptSupport;
import org.dromara.customer.ticket.support.InternalTicketStageSupport;
import org.dromara.customer.ticket.support.TicketHandlePaths;
import org.dromara.customer.water.domain.WaterDispatchStatuses;
import org.dromara.customer.water.domain.WaterTicketDispatch;
import org.dromara.customer.water.mapper.WaterTicketDispatchMapper;
import org.dromara.customer.water.service.WaterDistrictCatalog;
import org.dromara.customer.water.domain.dto.WaterVisitPolicyDtos;
import org.dromara.customer.water.service.WaterVisitPolicyService;
import org.dromara.customer.water.support.WaterVisitSupport;
import org.dromara.call.service.CallBusinessAssociationService;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.customer.ticket.event.TicketAiVisitArmRequested;
import org.dromara.customer.ticket.event.TicketSampleRequested;
import org.dromara.customer.ticket.event.TicketCreatedNoticeEvent;
import org.dromara.customer.ticket.event.TicketInternalNoticeEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.time.LocalDateTime;
import java.time.Duration;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ThreadLocalRandom;
import java.util.List;

@Service
@RequiredArgsConstructor
public class TicketApplicationServiceImpl implements TicketApplicationService {
    private static final DateTimeFormatter TICKET_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final TicketMapper ticketMapper;
    private final CustomerMapper customerMapper;
    private final FormTemplateMapper formTemplateMapper;
    private final DynamicFormSubmissionService formSubmissionService;
    private final DynamicFormQueryService formQueryService;
    private final CallBusinessAssociationService callBusinessAssociationService;
    private final ObjectProvider<WorkflowService> workflowServiceProvider;
    private final TicketDeadlineService ticketDeadlineService;
    private final TicketUrgencyLevelService ticketUrgencyLevelService;
    private final WaterTicketDispatchMapper waterTicketDispatchMapper;
    private final TicketProcessEventMapper ticketProcessEventMapper;
    private final WaterVisitPolicyService waterVisitPolicyService;
    private final ApplicationEventPublisher eventPublisher;
    private final TicketClaimService ticketClaimService;
    private final GovTicketSourceFilter govTicketSourceFilter;
    private final JdbcTemplate jdbcTemplate;
    private final WaterDistrictCatalog waterDistrictCatalog;
    private final InternalTicketStageSupport stageSupport;
    private final InternalTicketDeptSupport deptSupport;

    @Override
    public TableDataInfo<TicketResponse> page(TicketPageQuery query, PageQuery pageQuery) {
        TicketPageQuery safeQuery = query == null ? new TicketPageQuery() : query;
        Date createTimeBegin = DateUtils.parseDate(safeQuery.getCreateTimeBegin());
        Date createTimeEnd = DateUtils.parseDate(safeQuery.getCreateTimeEnd());
        LambdaQueryWrapper<Ticket> wrapper = new LambdaQueryWrapper<Ticket>()
            .like(safeQuery.getTicketNo() != null && !safeQuery.getTicketNo().isBlank(), Ticket::getTicketNo, safeQuery.getTicketNo())
            .like(safeQuery.getCallerNumber() != null && !safeQuery.getCallerNumber().isBlank(), Ticket::getCallerNumber, safeQuery.getCallerNumber())
            .eq(safeQuery.getSourceCallId() != null && !safeQuery.getSourceCallId().isBlank(), Ticket::getSourceCallId, safeQuery.getSourceCallId())
            .eq(safeQuery.getTicketStatus() != null, Ticket::getTicketStatus, safeQuery.getTicketStatus())
            .eq(safeQuery.getDeadlineStatus() != null, Ticket::getDeadlineStatus, safeQuery.getDeadlineStatus())
            .eq(safeQuery.getUrgencyCode() != null && !safeQuery.getUrgencyCode().isBlank(), Ticket::getUrgencyCode, safeQuery.getUrgencyCode())
            .eq(safeQuery.getTemplateId() != null, Ticket::getTemplateId, safeQuery.getTemplateId())
            .eq(safeQuery.getVisitMode() != null && !safeQuery.getVisitMode().isBlank(), Ticket::getVisitMode, safeQuery.getVisitMode())
            .eq(safeQuery.getBizTopic() != null && !safeQuery.getBizTopic().isBlank(), Ticket::getBizTopic, safeQuery.getBizTopic())
            .like(safeQuery.getAssignDeptName() != null && !safeQuery.getAssignDeptName().isBlank(), Ticket::getAssignDeptName, safeQuery.getAssignDeptName())
            .ge(createTimeBegin != null, Ticket::getCreateTime, createTimeBegin)
            .le(createTimeEnd != null, Ticket::getCreateTime, createTimeEnd);
        applyBizCategoryFilter(wrapper, safeQuery.getBizCategory());
        applyDistrictFilter(wrapper, safeQuery.getDistrict());
        applyKeywordFilter(wrapper, safeQuery.getKeyword());
        applyHandleStateFilter(wrapper, safeQuery.getHandleState());
        applyCallSourceFilter(wrapper, safeQuery.getCallSource());
        applyVisitStatusFilter(wrapper, safeQuery.getVisitStatus());
        applyTicketKindFilter(wrapper, safeQuery.getTicketKind());
        applyHandlePathFilter(wrapper, safeQuery.getHandlePath());
        if (Boolean.TRUE.equals(safeQuery.getAiSource())) {
            wrapper.and(w -> w.likeRight(Ticket::getSourceType, "AI")
                .or()
                .isNotNull(Ticket::getAiAgentId));
        }
        if (Boolean.TRUE.equals(safeQuery.getVisitOnly())) {
            wrapper.and(w -> w.in(Ticket::getVisitMode, List.of("MANUAL", "AI"))
                .or()
                .in(Ticket::getVisitStatus, List.of("PENDING", "IN_PROGRESS", "DONE", "FAILED", "INCOMPLETE")));
        }
        DynamicFormQueryService.QueryCondition dynamicCondition = formQueryService.build(
            FormBusinessType.TICKET, safeQuery.getTemplateId(), safeQuery.getDynamicFilters(), "cc_ticket");
        if (!dynamicCondition.isEmpty()) {
            wrapper.apply(dynamicCondition.sql(), dynamicCondition.parameters());
        }
        boolean internalList = TicketHandlePaths.INTERNAL.equals(TicketHandlePaths.normalize(safeQuery.getHandlePath()));
        if (internalList && StringUtils.hasText(safeQuery.getDispatchStatus())) {
            // 内部列表「当前节点」落在 current_node_name
            wrapper.eq(Ticket::getCurrentNodeName, safeQuery.getDispatchStatus().trim());
        }
        DispatchNodeFilter dispatchFilter = internalList
            ? null
            : normalizeDispatchStatusFilter(safeQuery.getDispatchStatus());
        // 列表排序 / 节点 EXISTS 均在 TicketMapper.xml，避免 Java 拼 SQL
        Page<Ticket> page;
        if (dispatchFilter == null) {
            page = LoginHelper.isLogin()
                ? ticketMapper.selectDataScopePageOrdered(pageQuery.build(), wrapper)
                : ticketMapper.selectPageOrdered(pageQuery.build(), wrapper);
        } else {
            page = ticketMapper.selectDataScopePageByDispatch(
                pageQuery.build(),
                wrapper,
                dispatchFilter.mode(),
                dispatchFilter.exactStatus(),
                dispatchFilter.readyStatuses());
        }
        List<Long> ticketIds = page.getRecords().stream().map(Ticket::getId).toList();
        Map<Long, Map<String, Object>> formDataByTicket = formSubmissionService.getFormData(FormBusinessType.TICKET, ticketIds);
        Map<Long, String> dispatchStatusByTicket = loadDispatchStatusMap(ticketIds);
        Map<Long, String> suggestedDeptByTicket = loadSuggestedDeptMap(ticketIds);
        var optionsByTicket = loadBusinessOptions(ticketIds);
        List<TicketResponse> responses = page.getRecords().stream().map(ticket -> {
            TicketResponse response = toResponse(ticket);
            response.setFormData(formDataByTicket.getOrDefault(ticket.getId(), Map.of()));
            if (TicketHandlePaths.isInternal(ticket.getHandlePath())) {
                // 内部单：环节用 currentNodeName，不跟二级回传
                response.setDispatchStatus(TicketHandlePaths.normalizeInternalNode(ticket.getCurrentNodeName()));
            } else {
                response.setDispatchStatus(dispatchStatusByTicket.get(ticket.getId()));
            }
            String suggested = suggestedDeptByTicket.get(ticket.getId());
            // 内部列表不展示「仅推荐」的管网，避免误当成内部转办部门
            if (TicketHandlePaths.isInternal(ticket.getHandlePath())
                && TicketHandlePaths.isPipeNetworkDept(suggested)
                && (ticket.getAssignDeptName() == null || ticket.getAssignDeptName().isBlank())) {
                suggested = null;
            }
            response.setSuggestedDeptName(suggested);
            applyBusinessLabels(response, optionsByTicket.getOrDefault(ticket.getId(), List.of()));
            return response;
        }).toList();
        return new TableDataInfo<>(responses, page.getTotal());
    }

    /**
     * SECONDARY：含历史 NULL；INTERNAL：本系统节点单，并按转办部门/建单人收窄。
     */
    private void applyHandlePathFilter(LambdaQueryWrapper<Ticket> wrapper, String handlePath) {
        String path = TicketHandlePaths.normalize(handlePath);
        if (path.isEmpty()) {
            applyInternalVisibilityOnMixedList(wrapper);
            return;
        }
        if (TicketHandlePaths.INTERNAL.equals(path)) {
            wrapper.eq(Ticket::getHandlePath, TicketHandlePaths.INTERNAL);
            applyInternalDeptVisibility(wrapper);
            return;
        }
        if (TicketHandlePaths.SECONDARY.equals(path)) {
            wrapper.and(w -> w.eq(Ticket::getHandlePath, TicketHandlePaths.SECONDARY)
                .or()
                .isNull(Ticket::getHandlePath)
                .or()
                .eq(Ticket::getHandlePath, ""));
        }
    }

    /** 内部工单：转办部门、坐席部门（创建部门）或建单人可见；超管、业务管理员不过滤。 */
    private void applyInternalDeptVisibility(LambdaQueryWrapper<Ticket> wrapper) {
        if (!LoginHelper.isLogin() || canViewAllInternalTickets()) {
            return;
        }
        Long deptId = resolveLoginDeptId();
        Long userId = resolveLoginUserId();
        String deptCode = deptId == null ? null : String.valueOf(deptId);
        wrapper.and(w -> {
            if (StringUtils.hasText(deptCode)) {
                w.eq(Ticket::getAssignDeptCode, deptCode)
                    .or()
                    .eq(Ticket::getCreateDept, deptId)
                    .or()
                    .apply("create_by IN (SELECT user_id FROM sys_user WHERE dept_id = {0} AND del_flag = '0')", deptId);
            } else {
                w.apply("1 = 0");
            }
            if (userId != null) {
                w.or().eq(Ticket::getCreateBy, userId);
            }
        });
    }

    /**
     * 全部/未指定路径的列表：非内部单照常可见；内部单仍按转办部门/建单人收窄。
     * 超管、业务管理员可看全部内部单。
     */
    private void applyInternalVisibilityOnMixedList(LambdaQueryWrapper<Ticket> wrapper) {
        if (!LoginHelper.isLogin() || canViewAllInternalTickets()) {
            return;
        }
        Long deptId = resolveLoginDeptId();
        Long userId = resolveLoginUserId();
        String deptCode = deptId == null ? null : String.valueOf(deptId);
        wrapper.and(w -> w
            .ne(Ticket::getHandlePath, TicketHandlePaths.INTERNAL)
            .or()
            .isNull(Ticket::getHandlePath)
            .or()
            .eq(Ticket::getHandlePath, "")
            .or(internal -> {
                internal.eq(Ticket::getHandlePath, TicketHandlePaths.INTERNAL);
                internal.and(scope -> {
                    if (StringUtils.hasText(deptCode)) {
                        scope.eq(Ticket::getAssignDeptCode, deptCode)
                            .or()
                            .eq(Ticket::getCreateDept, deptId)
                            .or()
                            .apply("create_by IN (SELECT user_id FROM sys_user WHERE dept_id = {0} AND del_flag = '0')", deptId);
                    } else {
                        scope.apply("1 = 0");
                    }
                    if (userId != null) {
                        scope.or().eq(Ticket::getCreateBy, userId);
                    }
                });
            }));
    }

    /** 超管、业务管理员可查看全部内部工单。 */
    private boolean canViewAllInternalTickets() {
        if (LoginHelper.isSuperAdmin()) {
            return true;
        }
        try {
            var user = LoginHelper.getLoginUser();
            if (user == null || user.getRolePermission() == null) {
                return false;
            }
            return user.getRolePermission().contains(TicketHandlePaths.BIZ_ADMIN_ROLE_KEY)
                || user.getRolePermission().contains("superadmin");
        } catch (Exception ignored) {
            return false;
        }
    }

    /**
     * Prefer sys_user.dept_id (source of truth). Session/token dept may be parent(100)
     * or lose snowflake precision.
     */
    private Long resolveLoginDeptId() {
        Long userId = resolveLoginUserId();
        Long dbDeptId = loadUserDeptId(userId);
        if (dbDeptId != null) {
            return dbDeptId;
        }
        try {
            var user = LoginHelper.getLoginUser();
            if (user != null && user.getDeptId() != null) {
                return user.getDeptId();
            }
        } catch (Exception ignored) {
            // fall through
        }
        return LoginHelper.getDeptId();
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

    private Long resolveLoginUserId() {
        try {
            var user = LoginHelper.getLoginUser();
            if (user != null && user.getUserId() != null) {
                return user.getUserId();
            }
        } catch (Exception ignored) {
            // fall through
        }
        return LoginHelper.getUserId();
    }

    @Override
    public TicketResponse get(Long id) {
        Ticket ticket = requireReadableTicket(id);
        ticket = healPipeNetworkAsSecondary(ticket);
        assertInternalTicketVisible(ticket);
        // 已上报但尚未分流的历史单：进详情时按策略补一次（与二级回写触发一致）
        ticket = catchUpInternalVisitPolicy(ticket);
        ticket = fillInternalStagePeople(ticket);
        TicketResponse response = toResponse(ticket);
        response.setFormData(formSubmissionService.getFormData(FormBusinessType.TICKET, id));
        if (TicketHandlePaths.isInternal(ticket.getHandlePath())) {
            response.setDispatchStatus(TicketHandlePaths.normalizeInternalNode(ticket.getCurrentNodeName()));
        } else {
            response.setDispatchStatus(loadDispatchStatusMap(List.of(id)).get(id));
        }
        String suggested = loadSuggestedDeptMap(List.of(id)).get(id);
        if (TicketHandlePaths.isInternal(ticket.getHandlePath())
            && TicketHandlePaths.isPipeNetworkDept(suggested)
            && (ticket.getAssignDeptName() == null || ticket.getAssignDeptName().isBlank())) {
            suggested = null;
        }
        response.setSuggestedDeptName(suggested);
        applyBusinessLabels(response, loadBusinessOptions(List.of(id)).getOrDefault(id, List.of()));
        applyFieldMapping(response, ticket.getTemplateId());
        return response;
    }

    /** 打开内部工单时补齐旧单缺失的派单人、环节电话和进场及时标记。 */
    private Ticket fillInternalStagePeople(Ticket ticket) {
        if (ticket == null || !TicketHandlePaths.isInternal(ticket.getHandlePath())) {
            return ticket;
        }
        if (!stageSupport.fillMissingStagePeople(ticket)) {
            return ticket;
        }
        ticketMapper.updateById(ticket);
        return ticket;
    }

    /**
     * 管网管理部只走二级推送：若误标为内部或残留签收节点，纠正为 SECONDARY。
     */
    private Ticket healPipeNetworkAsSecondary(Ticket ticket) {
        if (ticket == null || !TicketHandlePaths.isPipeNetworkDept(ticket.getAssignDeptName())) {
            return ticket;
        }
        boolean wrongPath = TicketHandlePaths.isInternal(ticket.getHandlePath());
        boolean leftoverNode = StringUtils.hasText(ticket.getCurrentNodeName())
            || StringUtils.hasText(ticket.getCurrentNodeCode())
            || ticket.getSignTime() != null
            || ticket.getInternalHandlerId() != null;
        if (!wrongPath && !leftoverNode) {
            return ticket;
        }
        ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
            .eq(Ticket::getId, ticket.getId())
            .set(Ticket::getHandlePath, TicketHandlePaths.SECONDARY)
            .set(Ticket::getCurrentNodeCode, null)
            .set(Ticket::getCurrentNodeName, null)
            .set(Ticket::getSignPerson, null)
            .set(Ticket::getSignTime, null)
            .set(Ticket::getAssignTime, null)
            .set(Ticket::getInternalHandlerId, null)
            .set(Ticket::getInternalHandlerName, null)
            .set(Ticket::getResponsiblePhone, null)
            .set(Ticket::getClaimUserId, null)
            .set(Ticket::getClaimUserName, null)
            .set(Ticket::getClaimAt, null));
        Ticket fixed = ticketMapper.selectById(ticket.getId());
        return fixed != null ? fixed : ticket;
    }

    /** 内部正式单到达触发节点后，按业务配置自动分流人工/智能体回访 */
    private Ticket catchUpInternalVisitPolicy(Ticket ticket) {
        if (ticket == null || !TicketHandlePaths.isInternal(ticket.getHandlePath())) {
            return ticket;
        }
        if (!WaterVisitSupport.isFormalTicket(ticket) || !WaterVisitSupport.isVisitUnset(ticket.getVisitMode())) {
            return ticket;
        }
        String status = TicketHandlePaths.normalizeInternalNode(
            ticket.getCurrentNodeName() == null ? "" : ticket.getCurrentNodeName());
        if (!waterVisitPolicyService.isVisitTriggerReady(status)) {
            return ticket;
        }
        if (!waterVisitPolicyService.hasJudgeFieldValue(ticket)) {
            return ticket;
        }
        WaterVisitPolicyDtos.DecisionView decision = waterVisitPolicyService.decide(
            ticket, waterVisitPolicyService.asJudgeDispatch(ticket));
        if (decision == null) {
            return ticket;
        }
        String visitMode = WaterVisitSupport.normalizeChannel(decision.getChannel());
        ticket.setVisitMode(visitMode);
        ticket.setVisitStatus(visitStatusFromMode(visitMode));
        ticketMapper.updateById(ticket);
        TicketProcessEvent event = new TicketProcessEvent();
        event.setTicketId(ticket.getId());
        event.setTicketNo(ticket.getTicketNo());
        event.setEventType("VISIT");
        event.setTitle("回访分流（策略自动）");
        event.setContent("内部节点「" + status + "」触发建议：" + WaterVisitSupport.modeLabel(visitMode));
        event.setExtraJson(JsonUtils.toJsonString(java.util.Map.of(
            "visitMode", visitMode,
            "auto", true,
            "reason", decision.getReason() == null ? "" : decision.getReason(),
            "dispatchStatus", status,
            "scope", "INTERNAL",
            "catchUp", true
        )));
        event.setOperatorId(0L);
        event.setOperatorName("系统");
        ticketProcessEventMapper.insert(event);
        if ("AI".equalsIgnoreCase(visitMode)) {
            eventPublisher.publishEvent(new TicketAiVisitArmRequested(TenantHelper.getTenantId(), ticket.getId()));
        }
        return ticket;
    }

    /** 内部工单详情：转办部门、坐席部门或建单人可见；超管、业务管理员可看全部。 */
    private void assertInternalTicketVisible(Ticket ticket) {
        if (ticket == null || !TicketHandlePaths.isInternal(ticket.getHandlePath())) {
            return;
        }
        if (!LoginHelper.isLogin() || canViewAllInternalTickets()) {
            return;
        }
        if (deptSupport.matchesAssignDepartment(ticket) || deptSupport.matchesCreateDepartment(ticket)) {
            return;
        }
        throw new ServiceException("工单不存在或无权访问");
    }

    private void applyFieldMapping(TicketResponse response, Long templateId) {
        if (response == null || templateId == null) return;
        String tenant = org.dromara.common.tenant.helper.TenantHelper.getTenantId();
        if (tenant == null || tenant.isBlank()) return;
        TicketMapper.TicketBusinessFields mapping = ticketMapper.selectTicketBusinessFields(tenant, templateId);
        if (mapping == null) return;
        response.setFieldMapping(new TicketResponse.FieldMapping(
            blankToNull(mapping.categoryField()),
            blankToNull(mapping.topicField()),
            blankToNull(mapping.regionField()),
            blankToNull(mapping.reasonField()),
            blankToNull(mapping.accountField()),
            blankToNull(mapping.phoneField())));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private Map<Long, List<TicketMapper.TicketBusinessOption>> loadBusinessOptions(List<Long> readableTicketIds) {
        if (readableTicketIds.isEmpty()) return Map.of();
        return ticketMapper.selectTicketBusinessOptions(readableTicketIds).stream()
            .collect(Collectors.groupingBy(TicketMapper.TicketBusinessOption::ticketId));
    }

    static void applyBusinessLabels(TicketResponse response, List<TicketMapper.TicketBusinessOption> options) {
        response.setBizCategoryLabel(resolveBusinessLabel(response.getBizCategory(), options, true,
            List.of("bizCategory", "level1", "业务类别", "一级类型")));
        response.setBizTopicLabel(resolveBusinessLabel(response.getBizTopic(), options, false,
            List.of("bizTopic", "level2", "业务主题", "二级主题")));
    }

    private static String resolveBusinessLabel(String value, List<TicketMapper.TicketBusinessOption> options,
                                               boolean category, List<String> legacyFields) {
        if (!StringUtils.hasText(value)) return null;
        var matches = options.stream().filter(option -> value.equals(option.optionValue())).toList();
        var exact = matches.stream().filter(option -> option.fieldCode().equals(category ? option.categoryField() : option.topicField()))
            .map(TicketMapper.TicketBusinessOption::optionLabel).distinct().toList();
        if (!exact.isEmpty()) return exact.size() == 1 ? exact.get(0) : null;
        var legacy = matches.stream().filter(option -> legacyFields.contains(option.fieldCode()))
            .map(TicketMapper.TicketBusinessOption::optionLabel).distinct().toList();
        return legacy.size() == 1 ? legacy.get(0) : null;
    }

    private Map<Long, String> loadSuggestedDeptMap(List<Long> readableTicketIds) {
        if (readableTicketIds.isEmpty()) return Map.of();
        Map<Long, String> suggestions = new java.util.HashMap<>();
        for (var suggestion : ticketMapper.selectRoutingSuggestions(readableTicketIds)) {
            suggestions.put(suggestion.ticketId(), suggestion.departmentName());
        }
        return suggestions;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long create(CreateTicketRequest request) {
        Ticket ticket = new Ticket();
        ticket.setTicketNo(createTicketNo());
        ticket.setTicketStatus(TicketStatus.OPEN);
        ticket.setCustomerId(request.getCustomerId());
        if (request.getTitle() != null && !request.getTitle().isBlank()) {
            ticket.setTitle(request.getTitle().trim());
        }
        ticket.setCallerNumber(request.getCallerNumber());
        ticket.setSourceCallId(request.getSourceCallId());
        ticket.setSourceType(request.getSourceType());
        ticket.setSourceDraftId(request.getSourceDraftId());
        ticket.setAiAgentId(request.getAiAgentId());
        ticket.setTemplateId(request.getTemplateId());
        applyWaterFields(ticket, request);
        String tenant = org.dromara.common.tenant.helper.TenantHelper.getTenantId();
        if (request.getTemplateId() != null && tenant != null && !tenant.isBlank()) {
            fillMappedBusinessFields(ticket, request.getFormData(),
                ticketMapper.selectTicketBusinessFields(tenant, request.getTemplateId()));
        }
        ensureTicketKindByCategory(ticket);
        if (!TicketHandlePaths.isPipeNetworkDept(ticket.getAssignDeptName())
            && "formal".equalsIgnoreCase(ticket.getTicketKind())
            && (ticket.getHandlePath() == null || ticket.getHandlePath().isBlank()
                || TicketHandlePaths.isInternal(ticket.getHandlePath()))) {
            ticket.setHandlePath(TicketHandlePaths.INTERNAL);
        }
        if (TicketHandlePaths.isInternal(ticket.getHandlePath()) && ticket.getDispatchAt() == null) {
            ticket.setCurrentNodeCode("PENDING_SIGN");
            ticket.setCurrentNodeName(TicketHandlePaths.NODE_PENDING_SIGN);
            stageSupport.stampDispatch(ticket);
        } else if (TicketHandlePaths.isInternal(ticket.getHandlePath())) {
            stageSupport.fillMissingStagePeople(ticket);
        }
        ticketUrgencyLevelService.applyToTicket(ticket, request.getUrgencyLevelId());
        FormTemplate template = requireTicketTemplate(request.getTemplateId());
        ticket.setWorkflowCode(normalizeWorkflowCode(template.getWorkflowCode()));
        ticket.setProcessStatus(BusinessStatusEnum.DRAFT.getStatus());
        ticketDeadlineService.initialize(ticket, template, new Date());
        ticketMapper.insert(ticket);
        formSubmissionService.validateAndSave(request.getTemplateId(), FormBusinessType.TICKET, ticket.getId(), request.getFormData());
        callBusinessAssociationService.associateTicket(request.getSourceCallId(), ticket.getId(), request.getCustomerId());
        syncCustomerAccountNo(request.getCustomerId(), ticket.getAccountNo());
        eventPublisher.publishEvent(new TicketCreatedNoticeEvent(
            ticket.getId(),
            ticket.getTicketNo(),
            ticket.getTicketKind(),
            ticket.getBizCategory(),
            ticket.getBizTopic(),
            ticket.getCallSource(),
            ticket.getCreateBy(),
            ticket.getSourceCallId()
        ));
        if (TicketHandlePaths.isInternal(ticket.getHandlePath())
            && StringUtils.hasText(ticket.getAssignDeptCode())) {
            eventPublisher.publishEvent(new TicketInternalNoticeEvent(
                TicketInternalNoticeEvent.ASSIGN_DEPT,
                ticket.getId(),
                ticket.getTicketNo(),
                ticket.getAssignDeptCode(),
                ticket.getAssignDeptName(),
                null,
                null,
                ticket.getCreateBy()
            ));
        }
        return ticket.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void submit(Long id) {
        Ticket ticket = requireTicket(id);
        if (ticket.getTicketStatus() != TicketStatus.OPEN) {
            throw new ServiceException("只有待处理工单可以提交流程");
        }
        if (ticket.getWorkflowCode() == null) {
            throw new ServiceException("当前工单模板未绑定工作流程");
        }
        WorkflowService workflowService = requireWorkflowService();
        Long existingInstanceId = workflowService.getInstanceIdByBusinessId(ticket.getId().toString());
        if (existingInstanceId != null) {
            throw new ServiceException("当前工单已经存在流程实例，请勿重复提交");
        }

        ticket.setTicketStatus(TicketStatus.PROCESSING);
        ticket.setProcessStatus(BusinessStatusEnum.WAITING.getStatus());
        ticket.setSubmittedAt(new Date());
        ticketMapper.updateById(ticket);

        StartProcessDTO startProcess = new StartProcessDTO();
        startProcess.setBusinessId(ticket.getId().toString());
        startProcess.setFlowCode(ticket.getWorkflowCode());
        startProcess.setVariables(buildWorkflowVariables(ticket));
        startProcess.getBizExt().setBusinessCode(ticket.getTicketNo());
        startProcess.getBizExt().setBusinessTitle("工单 " + ticket.getTicketNo());
        if (!workflowService.startCompleteTask(startProcess)) {
            throw new ServiceException("工单流程启动失败");
        }

        Long processInstanceId = workflowService.getInstanceIdByBusinessId(ticket.getId().toString());
        if (processInstanceId == null) {
            throw new ServiceException("工单流程已提交，但未找到流程实例");
        }
        String processStatus = workflowService.getBusinessStatus(ticket.getId().toString());
        if (BusinessStatusEnum.DRAFT.getStatus().equals(processStatus)) {
            throw new ServiceException("工单流程仍停留在提交节点，请检查首个中间节点是否配置为申请人节点");
        }

        Ticket update = new Ticket();
        update.setId(ticket.getId());
        update.setFlowInstanceId(processInstanceId);
        update.setProcessStatus(processStatus);
        ticketMapper.updateById(update);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void resolveDirectly(Long id) {
        resolveDirectly(id, null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void resolveDirectly(Long id, TicketCloseRequest request) {
        Ticket ticket = requireTicket(id);
        if (TicketHandlePaths.isInternal(ticket.getHandlePath())
            && !TicketHandlePaths.isPipeNetworkDept(ticket.getAssignDeptName())
            && !LoginHelper.isSuperAdmin()
            && !deptSupport.matchesCreateDepartment(ticket)) {
            throw new ServiceException("仅坐席部门可办结");
        }
        if (TicketHandlePaths.isInternal(ticket.getHandlePath())
            && !TicketHandlePaths.isPipeNetworkDept(ticket.getAssignDeptName())) {
            ticketClaimService.assertInternalAgentWritable(ticket);
        } else {
            ticketClaimService.assertWritable(ticket);
        }
        if (ticket.getTicketStatus() != TicketStatus.OPEN && ticket.getTicketStatus() != TicketStatus.PROCESSING) {
            throw new ServiceException("只有待处理或处理中的工单可以办结");
        }
        if (ticket.getFlowInstanceId() != null) {
            throw new ServiceException("工单已进入流程，不能直接办结");
        }
        WorkflowService workflowService = workflowServiceProvider.getIfAvailable();
        if (workflowService != null && workflowService.getInstanceIdByBusinessId(ticket.getId().toString()) != null) {
            throw new ServiceException("工单已存在流程实例，不能直接办结");
        }
        assertFormalReportedBeforeClose(ticket);
        assertVisitBeforeCloseIfRequired(ticket);
        TicketCloseRequest closeForm = normalizeCloseRequest(request, ticket);
        applyCloseToDispatch(ticket, closeForm);
        appendCloseEvent(ticket, closeForm);

        // 简易单：回访分流里开了「简易自动回访」时，办结补记智能体回访（创建时未带 AI 也能进调度）
        applySimpleAutoCallbackIfNeeded(ticket);

        ticket.setTicketStatus(TicketStatus.RESOLVED);
        ticket.setProcessStatus(BusinessStatusEnum.FINISH.getStatus());
        Date resolvedAt = new Date();
        ticket.setResolvedAt(resolvedAt);
        ticketDeadlineService.complete(ticket, resolvedAt);
        ticketMapper.updateById(ticket);
        eventPublisher.publishEvent(new TicketSampleRequested(ticket.getTenantId(), ticket.getId()));
        // 强制落库回访字段，避免 updateById 策略漏更；已成功回访的不降级为待回访
        if ("AI".equalsIgnoreCase(blankTo(ticket.getVisitMode(), ""))) {
            String status = blankTo(ticket.getVisitStatus(), "PENDING").toUpperCase();
            // 仅 PENDING/空态可被满意度兜成 DONE；FAILED/INCOMPLETE 保持原终态
            if (("PENDING".equals(status) || "IN_PROGRESS".equals(status) || "NONE".equals(status) || status.isBlank())
                && StringUtils.hasText(ticket.getAiSatisfaction())) {
                status = "DONE";
            }
            ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
                .eq(Ticket::getId, ticket.getId())
                .set(Ticket::getVisitMode, "AI")
                .set(Ticket::getVisitStatus, status));
            ticket.setVisitStatus(status);
        }
        publishAiVisitArmIfNeeded(ticket);
    }

    /** 简易/反馈单且策略开启简易自动回访：把暂不回访补成智能体待回访 */
    private void applySimpleAutoCallbackIfNeeded(Ticket ticket) {
        if (ticket == null) {
            return;
        }
        String kind = blankTo(ticket.getTicketKind(), "simple");
        if ("formal".equalsIgnoreCase(kind)) {
            return;
        }
        if (!WaterVisitSupport.isVisitUnset(ticket.getVisitMode())) {
            return;
        }
        if (!waterVisitPolicyService.simpleDefaultCallback()) {
            return;
        }
        if (!StringUtils.hasText(ticket.getTicketKind())) {
            ticket.setTicketKind("simple");
        }
        ticket.setVisitMode("AI");
        ticket.setVisitStatus("PENDING");
    }

    private void publishAiVisitArmIfNeeded(Ticket ticket) {
        if (ticket == null || ticket.getId() == null) {
            return;
        }
        if (!"AI".equalsIgnoreCase(blankTo(ticket.getVisitMode(), "NONE"))) {
            return;
        }
        // 回访已结束（含失败/未完成）时办结不再二次入队，避免办结后仍变「回访中」
        String visitStatus = blankTo(ticket.getVisitStatus(), "NONE").toUpperCase();
        if ("DONE".equals(visitStatus) || "FAILED".equals(visitStatus) || "INCOMPLETE".equals(visitStatus)) {
            return;
        }
        eventPublisher.publishEvent(new TicketAiVisitArmRequested(TenantHelper.getTenantId(), ticket.getId()));
    }

    /** 正式交办单需二级环节到「上报」（或已办结）后方可本侧办结；简易/反馈不限制 */
    private void assertFormalReportedBeforeClose(Ticket ticket) {
        if (!WaterVisitSupport.isFormalTicket(ticket)) {
            return;
        }
        WaterTicketDispatch dispatch = findDispatchForTicket(ticket);
        String status = dispatch == null ? null : dispatch.getDispatchStatus();
        if (!isReportedOrBeyond(status)) {
            throw new ServiceException("正式单需二级上报后方可办结");
        }
    }

    private boolean isReportedOrBeyond(String status) {
        return WaterDispatchStatuses.isReadyForCloseOrVisit(status);
    }

    /** 待回访兼容：库中 PENDING，或已选人工/智能但 status 仍为空/NONE */
    private void applyVisitStatusFilter(LambdaQueryWrapper<Ticket> wrapper, String visitStatus) {
        if (visitStatus == null || visitStatus.isBlank()) {
            return;
        }
        String status = visitStatus.trim().toUpperCase();
        if ("PENDING".equals(status)) {
            wrapper.and(w -> w.eq(Ticket::getVisitStatus, "PENDING")
                .or(q -> q.in(Ticket::getVisitMode, List.of("MANUAL", "AI"))
                    .and(inner -> inner.isNull(Ticket::getVisitStatus)
                        .or()
                        .eq(Ticket::getVisitStatus, "")
                        .or()
                        .eq(Ticket::getVisitStatus, "NONE"))));
            return;
        }
        wrapper.eq(Ticket::getVisitStatus, visitStatus.trim());
    }

    private record DispatchNodeFilter(String mode, String exactStatus, List<String> readyStatuses) {
    }

    /** 规范化列表「当前节点」筛选；节点文案来自 {@link WaterDispatchStatuses}，非法值丢弃。 */
    private DispatchNodeFilter normalizeDispatchStatusFilter(String dispatchStatus) {
        if (dispatchStatus == null || dispatchStatus.isBlank()) {
            return null;
        }
        String status = dispatchStatus.trim();
        if (WaterDispatchStatuses.FILTER_READY_CLOSE_VISIT.equalsIgnoreCase(status)) {
            return new DispatchNodeFilter(
                WaterDispatchStatuses.FILTER_READY_CLOSE_VISIT,
                null,
                WaterDispatchStatuses.READY_FOR_CLOSE_OR_VISIT);
        }
        if (WaterDispatchStatuses.FILTER_NOT_PUSHED.equals(status)) {
            return new DispatchNodeFilter(WaterDispatchStatuses.FILTER_MODE_NOT_PUSHED, null, null);
        }
        if (WaterDispatchStatuses.LIST_NODE_FILTERS.contains(status)) {
            return new DispatchNodeFilter(WaterDispatchStatuses.FILTER_MODE_EXACT, status, null);
        }
        return null;
    }

    /**
     * 正式单且策略开启时：
     * - 必须先选人工/智能回访（不能仍是 NONE/空）
     * - 人工/智能体均须回访完成（DONE）后再办结
     */
    private void assertVisitBeforeCloseIfRequired(Ticket ticket) {
        if (!WaterVisitSupport.isFormalTicket(ticket) || !waterVisitPolicyService.requireVisitBeforeClose()) {
            return;
        }
        String mode = ticket.getVisitMode() == null ? "" : ticket.getVisitMode().trim().toUpperCase();
        if (!StringUtils.hasText(mode) || "NONE".equals(mode)) {
            throw new ServiceException("当前策略要求正式单先完成回访分流（人工/智能），再办结或关闭");
        }
        String status = resolveVisitStatus(ticket.getVisitMode(), ticket.getVisitStatus(), ticket.getAiSatisfaction());
        if (!"DONE".equals(status)) {
            if ("AI".equals(mode)) {
                throw new ServiceException("当前策略要求正式单智能体回访完成后再办结或关闭");
            }
            throw new ServiceException("当前策略要求正式单人工回访先登记结果（满意度/意见），再办结或关闭");
        }
    }

    private TicketCloseRequest normalizeCloseRequest(TicketCloseRequest request, Ticket ticket) {
        TicketCloseRequest form = request == null ? new TicketCloseRequest() : request;
        if (form.getWorkHours() == null) {
            form.setWorkHours(BigDecimal.ONE);
        }
        String visitSat = ticket == null ? "" : blankTo(ticket.getAiSatisfaction(), "");
        String formSat = blankTo(form.getSatisfaction(), "");
        if (!StringUtils.hasText(formSat) || "未评价".equals(formSat)) {
            form.setSatisfaction(StringUtils.hasText(visitSat) ? visitSat : "未评价");
        }
        if (!StringUtils.hasText(form.getUserOpinion()) && ticket != null && StringUtils.hasText(ticket.getAiCustomerOpinion())) {
            form.setUserOpinion(ticket.getAiCustomerOpinion().trim());
        }
        if (!StringUtils.hasText(form.getResponsibility())) {
            form.setResponsibility("我方");
        }
        if (!StringUtils.hasText(form.getArrivalOnTime())) {
            form.setArrivalOnTime("及时");
        }
        if (ticket != null) {
            form.setOvertime(inferCloseOvertime(ticket, form.getWorkHours()));
            form.setResent("是".equals(blankTo(ticket.getResentFlag(), "")) ? "是" : "否");
            form.setTerminated("是".equals(blankTo(ticket.getTerminatedFlag(), "")) ? "是" : "否");
        } else {
            if (!StringUtils.hasText(form.getOvertime())) {
                form.setOvertime("未超时");
            }
            if (!StringUtils.hasText(form.getResent())) {
                form.setResent("否");
            }
            if (!StringUtils.hasText(form.getTerminated())) {
                form.setTerminated("否");
            }
        }
        if (!StringUtils.hasText(form.getQualified())) {
            form.setQualified("合格");
        }
        if (!StringUtils.hasText(form.getMisjudged())) {
            form.setMisjudged("没有误判");
        }
        return form;
    }

    private void applyCloseToDispatch(Ticket ticket, TicketCloseRequest form) {
        WaterTicketDispatch dispatch = findDispatchForTicket(ticket);
        if (dispatch == null) {
            // 简易办结无二级记录也可办结；正式单无 dispatch 时补一条本地办结态
            if (!"formal".equalsIgnoreCase(blankTo(ticket.getTicketKind(), "formal"))) {
                return;
            }
            dispatch = new WaterTicketDispatch();
            dispatch.setTicketId(ticket.getId());
            dispatch.setTicketNo(ticket.getTicketNo());
            dispatch.setExternalTicketNo(ticket.getExternalTicketNo());
        }
        Date now = new Date();
        dispatch.setDispatchStatus("办结");
        dispatch.setWorkHours(form.getWorkHours());
        // normalize 已优先带回访结果；若仍为空则保留二级已有值，避免被空覆盖
        String closeSatisfaction = blankTo(form.getSatisfaction(), "");
        if ((!StringUtils.hasText(closeSatisfaction) || "未评价".equals(closeSatisfaction))
            && StringUtils.hasText(dispatch.getSatisfaction())
            && !"未评价".equals(dispatch.getSatisfaction())) {
            closeSatisfaction = dispatch.getSatisfaction();
            form.setSatisfaction(closeSatisfaction);
        }
        String closeOpinion = blankTo(form.getUserOpinion(), "");
        if (!StringUtils.hasText(closeOpinion) && StringUtils.hasText(dispatch.getUserOpinion())) {
            closeOpinion = dispatch.getUserOpinion();
            form.setUserOpinion(closeOpinion);
        }
        dispatch.setSatisfaction(trimToNull(closeSatisfaction));
        dispatch.setResponsibility(trimToNull(form.getResponsibility()));
        dispatch.setUserOpinion(trimToNull(closeOpinion));
        dispatch.setArrivalOnTime(trimToNull(form.getArrivalOnTime()));
        dispatch.setOvertime(trimToNull(form.getOvertime()));
        dispatch.setQualified(trimToNull(form.getQualified()));
        dispatch.setResent(trimToNull(form.getResent()));
        dispatch.setIsTerminated(trimToNull(form.getTerminated()));
        dispatch.setMisjudged(trimToNull(form.getMisjudged()));
        dispatch.setRemark(trimToNull(form.getRemark()));
        dispatch.setCloseTime(now);
        dispatch.setCloser(operatorDisplayName());
        if (dispatch.getId() == null) {
            waterTicketDispatchMapper.insert(dispatch);
        } else {
            waterTicketDispatchMapper.updateById(dispatch);
        }
    }

    private void appendCloseEvent(Ticket ticket, TicketCloseRequest form) {
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("workHours", form.getWorkHours());
        extra.put("satisfaction", blankTo(form.getSatisfaction(), ""));
        extra.put("responsibility", blankTo(form.getResponsibility(), ""));
        extra.put("arrivalOnTime", blankTo(form.getArrivalOnTime(), ""));
        extra.put("overtime", blankTo(form.getOvertime(), ""));
        extra.put("qualified", blankTo(form.getQualified(), ""));
        extra.put("resent", blankTo(form.getResent(), ""));
        extra.put("terminated", blankTo(form.getTerminated(), ""));
        extra.put("misjudged", blankTo(form.getMisjudged(), ""));
        if (StringUtils.hasText(form.getUserOpinion())) {
            extra.put("userOpinion", form.getUserOpinion().trim());
        }
        if (StringUtils.hasText(form.getRemark())) {
            extra.put("remark", form.getRemark().trim());
        }

        String content = "工时" + form.getWorkHours() + "小时；满意度" + form.getSatisfaction()
            + "；责任方" + form.getResponsibility()
            + "；进场" + form.getArrivalOnTime()
            + "；超时" + form.getOvertime()
            + "；合格" + form.getQualified()
            + "；重发" + form.getResent()
            + "；终止" + form.getTerminated()
            + "；误判" + form.getMisjudged();
        if (StringUtils.hasText(form.getUserOpinion())) {
            content += "；用户意见：" + form.getUserOpinion().trim();
        }
        if (StringUtils.hasText(form.getRemark())) {
            content += "；备注：" + form.getRemark().trim();
        }

        TicketProcessEvent event = new TicketProcessEvent();
        event.setTicketId(ticket.getId());
        event.setTicketNo(ticket.getTicketNo());
        event.setEventType("CLOSE");
        event.setTitle("办结");
        event.setContent(content);
        event.setExtraJson(JsonUtils.toJsonString(extra));
        event.setOperatorId(LoginHelper.getUserId());
        event.setOperatorName(operatorDisplayName());
        ticketProcessEventMapper.insert(event);
    }

    private WaterTicketDispatch findDispatchForTicket(Ticket ticket) {
        if (ticket.getId() != null) {
            WaterTicketDispatch byId = waterTicketDispatchMapper.selectOne(
                new LambdaQueryWrapper<WaterTicketDispatch>()
                    .eq(WaterTicketDispatch::getTicketId, ticket.getId())
                    .last("LIMIT 1"));
            if (byId != null) {
                return byId;
            }
        }
        LambdaQueryWrapper<WaterTicketDispatch> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(ticket.getExternalTicketNo())) {
            wrapper.eq(WaterTicketDispatch::getExternalTicketNo, ticket.getExternalTicketNo());
        } else if (StringUtils.hasText(ticket.getTicketNo())) {
            wrapper.eq(WaterTicketDispatch::getTicketNo, ticket.getTicketNo());
        } else {
            return null;
        }
        wrapper.last("LIMIT 1");
        return waterTicketDispatchMapper.selectOne(wrapper);
    }

    private String operatorDisplayName() {
        try {
            var user = LoginHelper.getLoginUser();
            if (user != null && StringUtils.hasText(user.getNickname())) {
                return user.getNickname();
            }
        } catch (Exception ignored) {
            // fall through
        }
        String username = LoginHelper.getUsername();
        return StringUtils.hasText(username) ? username : "系统";
    }

    private String inferCloseOvertime(Ticket ticket, BigDecimal workHours) {
        Date signTime = ticket.getSignTime();
        Date reportTime = ticket.getReportTime();
        if (signTime == null || reportTime == null || workHours == null || reportTime.before(signTime)) {
            return "未超时";
        }
        long elapsed = reportTime.getTime() - signTime.getTime();
        long limit = workHours.multiply(BigDecimal.valueOf(3_600_000L)).longValue();
        return elapsed > limit ? "超时" : "未超时";
    }

    private String blankTo(String value, String fallback) {
        return StringUtils.hasText(value) ? value.trim() : fallback;
    }

    private String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void close(Long id) {
        Ticket ticket = requireTicket(id);
        if (ticket.getTicketStatus() != TicketStatus.RESOLVED) {
            throw new ServiceException("只有已解决工单可以关闭");
        }
        assertVisitBeforeCloseIfRequired(ticket);
        ticket.setTicketStatus(TicketStatus.CLOSED);
        ticket.setClosedAt(new Date());
        ticketMapper.updateById(ticket);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateDeadline(Long id, UpdateTicketDeadlineRequest request) {
        Ticket ticket = requireTicket(id);
        ticketClaimService.assertWritable(ticket);
        if (ticket.getTicketStatus() != TicketStatus.OPEN && ticket.getTicketStatus() != TicketStatus.PROCESSING) {
            throw new ServiceException("只有待处理或处理中的工单可以修改办结时限");
        }
        boolean enabled = Boolean.TRUE.equals(request.getEnabled());
        Date now = new Date();
        if (enabled && request.getDueAt() == null) {
            throw new ServiceException("请选择工单截止时间");
        }
        if (enabled && !request.getDueAt().after(now)) {
            throw new ServiceException("工单截止时间必须晚于当前时间");
        }
        ticketDeadlineService.configure(ticket, enabled, request.getDueAt(), request.getRemindBeforeMinutes(), now);
        LambdaUpdateWrapper<Ticket> update = new LambdaUpdateWrapper<Ticket>()
            .eq(Ticket::getId, ticket.getId())
            .in(Ticket::getTicketStatus, TicketStatus.OPEN, TicketStatus.PROCESSING)
            .set(Ticket::getResolutionLimitMinutes, ticket.getResolutionLimitMinutes())
            .set(Ticket::getDueAt, ticket.getDueAt())
            .set(Ticket::getRemindAt, ticket.getRemindAt())
            .set(Ticket::getDeadlineStatus, ticket.getDeadlineStatus())
            .set(Ticket::getDueSoonRemindedAt, ticket.getDueSoonRemindedAt())
            .set(Ticket::getOverdueAt, ticket.getOverdueAt())
            .set(Ticket::getOverdueRemindedAt, ticket.getOverdueRemindedAt());
        if (ticketMapper.update(null, update) != 1) {
            throw new ServiceException("工单状态已变化，请刷新后重试");
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateUrgency(Long id, UpdateTicketUrgencyRequest request) {
        Ticket ticket = requireTicket(id);
        ticketClaimService.assertWritable(ticket);
        ticketUrgencyLevelService.applyToTicket(ticket, request.getUrgencyLevelId());
        if (ticketMapper.updateById(ticket) != 1) {
            throw new ServiceException("工单已被其他用户修改，请刷新后重试");
        }
    }

    private String createTicketNo() {
        return "TK" + LocalDateTime.now().format(TICKET_TIME_FORMAT) + ThreadLocalRandom.current().nextInt(1000, 10000);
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

    private Ticket requireReadableTicket(Long id) {
        Ticket ticket = LoginHelper.isLogin()
            ? ticketMapper.selectDataScopeById(id)
            : ticketMapper.selectById(id);
        if (ticket == null && LoginHelper.isLogin()) {
            WorkflowService workflowService = workflowServiceProvider.getIfAvailable();
            if (workflowService != null && workflowService.hasCurrentUserTaskAccess(String.valueOf(id))) {
                ticket = ticketMapper.selectById(id);
            }
        }
        if (ticket == null) {
            throw new ServiceException("工单不存在或无权访问");
        }
        return ticket;
    }

    private FormTemplate requireTicketTemplate(Long templateId) {
        if (templateId == null) {
            throw new ServiceException("请选择工单模板");
        }
        FormTemplate template = formTemplateMapper.selectById(templateId);
        if (template == null || template.getBusinessType() != FormBusinessType.TICKET || !Boolean.TRUE.equals(template.getEnabled())) {
            throw new ServiceException("工单模板不存在或未启用");
        }
        return template;
    }

    private WorkflowService requireWorkflowService() {
        WorkflowService workflowService = workflowServiceProvider.getIfAvailable();
        if (workflowService == null) {
            throw new ServiceException("工作流功能未启用");
        }
        return workflowService;
    }

    private String normalizeWorkflowCode(String workflowCode) {
        return workflowCode == null || workflowCode.isBlank() ? null : workflowCode.trim();
    }

    private Map<String, Object> buildWorkflowVariables(Ticket ticket) {
        Map<String, Object> entity = new HashMap<>();
        entity.put("ticketId", ticket.getId());
        entity.put("ticketNo", ticket.getTicketNo());
        entity.put("customerId", ticket.getCustomerId());
        entity.put("callerNumber", ticket.getCallerNumber());
        entity.put("sourceCallId", ticket.getSourceCallId());
        entity.put("templateId", ticket.getTemplateId());
        entity.put("urgencyCode", ticket.getUrgencyCode());
        entity.put("urgencyName", ticket.getUrgencyName());
        entity.put("urgencyWeight", ticket.getUrgencyWeight());
        Map<String, Object> variables = new HashMap<>();
        variables.put("entity", entity);
        return variables;
    }

    private Map<Long, String> loadDispatchStatusMap(List<Long> ticketIds) {
        if (ticketIds == null || ticketIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<WaterTicketDispatch> rows = waterTicketDispatchMapper.selectList(
            new LambdaQueryWrapper<WaterTicketDispatch>().in(WaterTicketDispatch::getTicketId, ticketIds));
        if (rows == null || rows.isEmpty()) {
            return Collections.emptyMap();
        }
        return rows.stream()
            .filter(row -> row.getTicketId() != null)
            .collect(Collectors.toMap(WaterTicketDispatch::getTicketId, WaterTicketDispatch::getDispatchStatus, (a, b) -> a));
    }

    private TicketResponse toResponse(Ticket ticket) {
        TicketResponse response = new TicketResponse();
        response.setId(ticket.getId());
        response.setTicketNo(ticket.getTicketNo());
        response.setTitle(ticket.getTitle());
        response.setTicketStatus(ticket.getTicketStatus());
        response.setUrgencyLevelId(ticket.getUrgencyLevelId());
        response.setUrgencyCode(ticket.getUrgencyCode());
        response.setUrgencyName(ticket.getUrgencyName());
        response.setUrgencyWeight(ticket.getUrgencyWeight());
        response.setUrgencyColor(ticket.getUrgencyColor());
        response.setCustomerId(ticket.getCustomerId());
        response.setCallerNumber(ticket.getCallerNumber());
        response.setSourceCallId(ticket.getSourceCallId());
        response.setSourceType(ticket.getSourceType());
        response.setSourceDraftId(ticket.getSourceDraftId());
        response.setAiAgentId(ticket.getAiAgentId());
        response.setTemplateId(ticket.getTemplateId());
        response.setTicketKind(ticket.getTicketKind());
        response.setBizCategory(ticket.getBizCategory());
        response.setBizTopic(ticket.getBizTopic());
        response.setDistrict(ticket.getDistrict());
        response.setAccountNo(ticket.getAccountNo());
        response.setAssignDeptCode(ticket.getAssignDeptCode());
        response.setAssignDeptName(ticket.getAssignDeptName());
        response.setCreateBy(ticket.getCreateBy());
        response.setCreateDept(deptSupport.resolveCreateDeptId(ticket));
        response.setHandlePath(ticket.getHandlePath());
        response.setExternalTicketNo(ticket.getExternalTicketNo());
        response.setOutageHit(ticket.getOutageHit());
        response.setCallSource(ticket.getCallSource());
        response.setSourceRefNo(ticket.getSourceRefNo());
        response.setCallReason(ticket.getCallReason());
        response.setAuditStatus(ticket.getAuditStatus());
        response.setReturnStatus(ticket.getReturnStatus());
        response.setReturnChannel(ticket.getReturnChannel());
        response.setReturnRefNo(ticket.getReturnRefNo());
        response.setReturnContent(ticket.getReturnContent());
        response.setMediaChecked(ticket.getMediaChecked());
        response.setMediaCheckNote(ticket.getMediaCheckNote());
        response.setVisitMode(ticket.getVisitMode());
        response.setVisitStatus(resolveVisitStatus(ticket.getVisitMode(), ticket.getVisitStatus(), ticket.getAiSatisfaction()));
        response.setAiSatisfaction(ticket.getAiSatisfaction());
        response.setAiCustomerOpinion(ticket.getAiCustomerOpinion());
        response.setWorkflowCode(ticket.getWorkflowCode());
        response.setProcessStatus(ticket.getProcessStatus());
        response.setFlowInstanceId(ticket.getFlowInstanceId());
        response.setCurrentNodeCode(ticket.getCurrentNodeCode());
        response.setCurrentNodeName(ticket.getCurrentNodeName());
        response.setSubmittedAt(toLocalDateTime(ticket.getSubmittedAt()));
        response.setResolvedAt(toLocalDateTime(ticket.getResolvedAt()));
        response.setClosedAt(toLocalDateTime(ticket.getClosedAt()));
        response.setResolutionLimitMinutes(ticket.getResolutionLimitMinutes());
        response.setDueAt(toLocalDateTime(ticket.getDueAt()));
        response.setRemindAt(toLocalDateTime(ticket.getRemindAt()));
        response.setDeadlineStatus(ticket.getDeadlineStatus());
        if (ticket.getDueAt() != null) {
            response.setRemainingSeconds(Duration.between(LocalDateTime.now(), toLocalDateTime(ticket.getDueAt())).getSeconds());
        }
        response.setCreateTime(toLocalDateTime(ticket.getCreateTime()));
        response.setClaimUserId(ticket.getClaimUserId());
        response.setClaimUserName(ticket.getClaimUserName());
        response.setClaimAt(toLocalDateTime(ticket.getClaimAt()));
        response.setClaimedByMe(ticketClaimService.isClaimedByMe(ticket));
        response.setInternalHandlerId(ticket.getInternalHandlerId());
        response.setInternalHandlerName(ticket.getInternalHandlerName());
        response.setHandleResult(ticket.getHandleResult());
        response.setHandleAttachments(ticket.getHandleAttachments());
        response.setProcessAt(toLocalDateTime(ticket.getProcessAt()));
        response.setProcessPerson(ticket.getProcessPerson());
        response.setProcessPhone(ticket.getProcessPhone());
        response.setCompleteAt(toLocalDateTime(ticket.getCompleteAt()));
        response.setCompletePerson(ticket.getCompletePerson());
        response.setCompletePhone(ticket.getCompletePhone());
        response.setCompleteNote(ticket.getCompleteNote());
        response.setCompleteAttachments(ticket.getCompleteAttachments());
        response.setArrivalAt(toLocalDateTime(ticket.getArrivalAt()));
        response.setArrivalNote(ticket.getArrivalNote());
        response.setArrivalAttachments(ticket.getArrivalAttachments());
        response.setArrivePerson(ticket.getArrivePerson());
        response.setArrivePhone(ticket.getArrivePhone());
        response.setSignPerson(ticket.getSignPerson());
        response.setSignPhone(ticket.getSignPhone());
        response.setSignTime(toLocalDateTime(ticket.getSignTime()));
        response.setAssignTime(toLocalDateTime(ticket.getAssignTime()));
        response.setResponsiblePhone(ticket.getResponsiblePhone());
        response.setExpectedArrivalAt(toLocalDateTime(ticket.getExpectedArrivalAt()));
        response.setExpectedArrivalSystemAt(toLocalDateTime(ticket.getExpectedArrivalSystemAt()));
        response.setActualArrivalSystemAt(toLocalDateTime(ticket.getActualArrivalSystemAt()));
        response.setEventCause(ticket.getEventCause());
        response.setHandleMeasure(ticket.getHandleMeasure());
        response.setReportTime(toLocalDateTime(ticket.getReportTime()));
        response.setReporterName(ticket.getReporterName());
        response.setReportPhone(ticket.getReportPhone());
        response.setReportSummary(ticket.getReportSummary());
        response.setSkipArrival(ticket.getSkipArrival());
        response.setArrivalOnTime(ticket.getArrivalOnTime());
        response.setOvertimeFlag(ticket.getOvertimeFlag());
        response.setQualifiedFlag(ticket.getQualifiedFlag());
        response.setResentFlag(ticket.getResentFlag());
        response.setTerminatedFlag(ticket.getTerminatedFlag());
        response.setUrgedFlag(ticket.getUrgedFlag());
        response.setMisjudgedFlag(ticket.getMisjudgedFlag());
        response.setWorkHours(ticket.getWorkHours());
        response.setCloseSatisfaction(ticket.getCloseSatisfaction());
        response.setCloseResponsibility(ticket.getCloseResponsibility());
        response.setCloseUserOpinion(ticket.getCloseUserOpinion());
        response.setCloseRemark(ticket.getCloseRemark());
        response.setCloserName(ticket.getCloserName());
        response.setCloserPhone(ticket.getCloserPhone());
        response.setDispatchPerson(ticket.getDispatchPerson());
        response.setDispatchPhone(ticket.getDispatchPhone());
        response.setDispatchAt(toLocalDateTime(ticket.getDispatchAt()));
        if (TicketHandlePaths.isInternal(ticket.getHandlePath())) {
            response.setInternalFollowUps(loadInternalFollowUps(ticket.getId()));
        }
        return response;
    }

    private java.util.List<TicketResponse.InternalFollowUpItem> loadInternalFollowUps(Long ticketId) {
        if (ticketId == null) {
            return java.util.List.of();
        }
        java.util.List<TicketProcessEvent> events = ticketProcessEventMapper.selectList(
            new LambdaQueryWrapper<TicketProcessEvent>()
                .eq(TicketProcessEvent::getTicketId, ticketId)
                .eq(TicketProcessEvent::getEventType, "INTERNAL_FOLLOW")
                .orderByAsc(TicketProcessEvent::getCreateTime)
                .orderByAsc(TicketProcessEvent::getId));
        if (events == null || events.isEmpty()) {
            return java.util.List.of();
        }
        java.util.List<TicketResponse.InternalFollowUpItem> items = new java.util.ArrayList<>();
        for (TicketProcessEvent event : events) {
            TicketResponse.InternalFollowUpItem item = new TicketResponse.InternalFollowUpItem();
            item.setContent(event.getContent());
            item.setOperatorName(event.getOperatorName());
            item.setOperatedAt(event.getCreateTime() == null ? null
                : toLocalDateTime(event.getCreateTime())
                    .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
            if (StringUtils.hasText(event.getExtraJson())) {
                try {
                    @SuppressWarnings("unchecked")
                    java.util.Map<String, Object> extra = JsonUtils.parseObject(event.getExtraJson(), java.util.Map.class);
                    if (extra != null) {
                        Object dept = extra.get("deptName");
                        Object attach = extra.get("attachments");
                        if (dept != null) {
                            item.setDeptName(String.valueOf(dept));
                        }
                        if (attach != null) {
                            item.setAttachments(String.valueOf(attach));
                        }
                    }
                } catch (Exception ignored) {
                    // ignore malformed extra
                }
            }
            items.add(item);
        }
        return items;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TicketResponse claim(Long id) {
        ticketClaimService.claim(id);
        return get(id);
    }

    private LocalDateTime toLocalDateTime(Date date) {
        return date == null ? null : date.toInstant().atZone(ZoneId.systemDefault()).toLocalDateTime();
    }

    /** 回访状态：优先落库明确状态；已选人工/智能体时 NONE 视为待回访，避免列表显示「暂不回访」 */
    public static String resolveVisitStatus(String visitMode, String visitStatus, String satisfaction) {
        String mode = visitMode == null ? "" : visitMode.trim().toUpperCase();
        String status = visitStatus == null ? "" : visitStatus.trim().toUpperCase();
        boolean hasSatisfaction = satisfaction != null && !satisfaction.isBlank();
        // 终态以库值为准；失败/未完成不因满意度文案盖成已回访
        if ("FAILED".equals(status) || "INCOMPLETE".equals(status) || "DONE".equals(status)) {
            return status;
        }
        // 待回访/回访中若已采到满意度，按已回访展示（兜底：成功后又被误写回 PENDING）
        if (hasSatisfaction && ("PENDING".equals(status) || "IN_PROGRESS".equals(status)
            || status.isEmpty() || "NONE".equals(status))) {
            return "DONE";
        }
        if ("PENDING".equals(status) || "IN_PROGRESS".equals(status)) {
            return status;
        }
        if (hasSatisfaction) {
            return "DONE";
        }
        if (!status.isEmpty() && !"NONE".equals(status)) {
            return status;
        }
        if (mode.isEmpty() || "NONE".equals(mode)) {
            return "NONE";
        }
        if ("MANUAL".equals(mode) || "AI".equals(mode)) {
            return "PENDING";
        }
        return "NONE";
    }

    public static String visitStatusFromMode(String visitMode) {
        String mode = visitMode == null ? "" : visitMode.trim().toUpperCase();
        if (mode.isEmpty() || "NONE".equals(mode)) {
            return "NONE";
        }
        if ("MANUAL".equals(mode) || "AI".equals(mode)) {
            return "PENDING";
        }
        return "NONE";
    }

    private void applyBizCategoryFilter(LambdaQueryWrapper<Ticket> wrapper, String bizCategory) {
        if (bizCategory == null || bizCategory.isBlank()) {
            return;
        }
        List<String> values = categoryMatchValues(bizCategory.trim());
        wrapper.in(Ticket::getBizCategory, values);
    }

    private void applyDistrictFilter(LambdaQueryWrapper<Ticket> wrapper, String district) {
        if (district == null || district.isBlank()) {
            return;
        }
        List<String> values = waterDistrictCatalog.matchValues(district);
        if (values.isEmpty()) {
            wrapper.like(Ticket::getDistrict, district.trim());
            return;
        }
        wrapper.in(Ticket::getDistrict, values);
    }

    private void applyKeywordFilter(LambdaQueryWrapper<Ticket> wrapper, String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return;
        }
        String trimmed = keyword.trim();
        final String text = trimmed.length() > 50 ? trimmed.substring(0, 50) : trimmed;
        String like = "%" + text + "%";
        wrapper.and(w -> w.like(Ticket::getTicketNo, text)
            .or()
            .like(Ticket::getTitle, text)
            .or()
            .like(Ticket::getCallReason, text)
            .or()
            .like(Ticket::getCallerNumber, text)
            .or()
            .apply(
                "EXISTS (SELECT 1 FROM cc_form_submission s WHERE s.deleted = 0 AND s.business_type = 'TICKET' AND s.business_id = cc_ticket.id AND CAST(s.form_data AS CHAR) LIKE {0})",
                like));
    }

    private void applyHandleStateFilter(LambdaQueryWrapper<Ticket> wrapper, String handleState) {
        if (handleState == null || handleState.isBlank()) {
            return;
        }
        String state = handleState.trim().toUpperCase();
        if ("RESENT".equals(state)) {
            wrapper.eq(Ticket::getResentFlag, "是");
            return;
        }
        if ("TERMINATED".equals(state)) {
            wrapper.and(w -> w.eq(Ticket::getTerminatedFlag, "是")
                .or()
                .eq(Ticket::getCurrentNodeName, "终止")
                .or()
                .eq(Ticket::getCurrentNodeName, "已终止")
                .or()
                .apply("EXISTS (SELECT 1 FROM cc_water_ticket_dispatch d WHERE d.deleted = 0 AND d.ticket_id = cc_ticket.id AND d.dispatch_status IN ('终止', '已终止'))"));
        }
    }

    private static List<String> categoryMatchValues(String bizCategory) {
        LinkedHashSet<String> values = new LinkedHashSet<>();
        values.add(bizCategory);
        String key = bizCategory.toLowerCase();
        if ("业务报修".equals(bizCategory) || "repair".equals(key)) {
            values.add("业务报修");
            values.add("repair");
        } else if ("业务投诉".equals(bizCategory) || "complaint".equals(key)) {
            values.add("业务投诉");
            values.add("complaint");
        } else if ("业务咨询".equals(bizCategory) || "consult".equals(key)) {
            values.add("业务咨询");
            values.add("consult");
        } else if ("信息反馈".equals(bizCategory) || "feedback".equals(key)) {
            values.add("信息反馈");
            values.add("feedback");
        }
        return new ArrayList<>(values);
    }

    private void applyCallSourceFilter(LambdaQueryWrapper<Ticket> wrapper, String callSource) {
        if (callSource == null || callSource.isBlank()) {
            return;
        }
        String source = callSource.trim();
        if ("GOV".equalsIgnoreCase(source) || "GOVERNMENT".equalsIgnoreCase(source)) {
            govTicketSourceFilter.apply(wrapper);
            return;
        }
        wrapper.in(Ticket::getCallSource, callSourceMatchValues(source));
    }

    private static List<String> callSourceMatchValues(String source) {
        LinkedHashSet<String> values = new LinkedHashSet<>();
        values.add(source);
        String key = source.replace("_", "").toLowerCase();
        if ("user".equals(key) || "用户".equals(source) || "用户来电".equals(source)) {
            values.add("USER");
            values.add("user");
            values.add("用户");
            values.add("用户来电");
        } else if ("internalstaff".equals(key) || "内部人员".equals(source)) {
            values.add("INTERNAL_STAFF");
            values.add("internalStaff");
            values.add("内部人员");
        } else if ("gov12345".equals(key) || "12345".equals(source) || "12345转办".equals(source)) {
            values.add("GOV_12345");
            values.add("12345");
            values.add("12345转办");
        } else if ("municipalgovernment".equals(key) || "市政府".equals(source)) {
            values.add("municipalGovernment");
            values.add("市政府");
        } else if ("propertymanagementcompany".equals(key) || "物业公司".equals(source)) {
            values.add("propertyManagementCompany");
            values.add("物业公司");
        } else if ("media".equals(key) || "媒体来电".equals(source)) {
            values.add("MEDIA");
            values.add("媒体来电");
        } else if ("dept".equals(key) || "部门反馈".equals(source)) {
            values.add("DEPT");
            values.add("部门反馈");
        }
        return new ArrayList<>(values);
    }

    private void applyTicketKindFilter(LambdaQueryWrapper<Ticket> wrapper, String ticketKind) {
        if (ticketKind == null || ticketKind.isBlank() || "ALL".equalsIgnoreCase(ticketKind)) {
            return;
        }
        String kind = ticketKind.trim();
        if ("formal".equalsIgnoreCase(kind)) {
            // 兼容历史未写 kind 的交办单
            wrapper.and(w -> w.eq(Ticket::getTicketKind, "formal").or().isNull(Ticket::getTicketKind).or().eq(Ticket::getTicketKind, ""));
            return;
        }
        if ("simple".equalsIgnoreCase(kind)) {
            // 信息反馈已并入简易；兼容历史 ticket_kind=feedback
            wrapper.and(w -> w.eq(Ticket::getTicketKind, "simple").or().eq(Ticket::getTicketKind, "feedback"));
            return;
        }
        if ("feedback".equalsIgnoreCase(kind)) {
            wrapper.and(w -> w.eq(Ticket::getTicketKind, "feedback").or().eq(Ticket::getTicketKind, "simple"));
            return;
        }
        wrapper.eq(Ticket::getTicketKind, kind);
    }

    /**
     * 按 {@code cc_ticket_routing_policy} 配置的 fieldCode，把表单值写入工单基础信息列。
     * 未配置策略或字段编码为空时跳过对应列。
     */
    static void fillMappedBusinessFields(Ticket ticket, Map<String, Object> data, TicketMapper.TicketBusinessFields mapping) {
        if (data == null || mapping == null) return;
        ticket.setBizCategory(mappedField(ticket.getBizCategory(), data, mapping.categoryField()));
        ticket.setBizTopic(mappedField(ticket.getBizTopic(), data, mapping.topicField()));
        ticket.setDistrict(mappedField(ticket.getDistrict(), data, mapping.regionField()));
        ticket.setCallReason(mappedField(ticket.getCallReason(), data, mapping.reasonField()));
        ticket.setAccountNo(mappedField(ticket.getAccountNo(), data, mapping.accountField()));
        if (isBlank(ticket.getCallerNumber())) {
            ticket.setCallerNumber(mappedField(null, data, mapping.phoneField()));
        }
    }

    private static String mappedField(String original, Map<String, Object> data, String key) {
        if (original != null && !original.isBlank() || key == null || key.isBlank()) return original;
        Object value = data.get(key);
        if (value == null) return original;
        String text = String.valueOf(value).trim();
        return text.isEmpty() || "null".equalsIgnoreCase(text) ? original : text;
    }

    /**
     * 报修/投诉默认按正式单；但坐席已明确选「简易办结」(simple) 或反馈单时不得改写，
     * 否则取消「是否创建工单」后仍被当成正式单，办结会误报「需二级上报」。
     */
    static void ensureTicketKindByCategory(Ticket ticket) {
        if (ticket == null) return;
        String kind = ticket.getTicketKind();
        if (StringUtils.hasText(kind)) {
            return;
        }
        String category = ticket.getBizCategory() == null ? "" : ticket.getBizCategory().trim();
        boolean formalCategory = "repair".equalsIgnoreCase(category)
            || "complaint".equalsIgnoreCase(category)
            || "业务报修".equals(category)
            || "业务投诉".equals(category);
        if (formalCategory) {
            ticket.setTicketKind("formal");
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /** 建单时把户号回写客户主表，避免只落工单、客户列表仍空 */
    private void syncCustomerAccountNo(Long customerId, String accountNo) {
        if (customerId == null || !StringUtils.hasText(accountNo)) {
            return;
        }
        String normalized = accountNo.trim();
        customerMapper.update(null, new LambdaUpdateWrapper<Customer>()
            .eq(Customer::getId, customerId)
            .and(w -> w.isNull(Customer::getAccountNo)
                .or().eq(Customer::getAccountNo, "")
                .or().ne(Customer::getAccountNo, normalized))
            .set(Customer::getAccountNo, normalized));
    }

    /**
     * 写入明确请求入参与稳定英文表单键；类别/主题/区域/描述/户号/电话等业务投影
     * 一律交给 {@link #fillMappedBusinessFields}（routing_policy.fieldCode），禁止中文名猜测。
     */
    private void applyWaterFields(Ticket ticket, CreateTicketRequest request) {
        Map<String, Object> formData = request.getFormData() == null ? Map.of() : request.getFormData();
        ticket.setTicketKind(firstText(request.getTicketKind(), formText(formData, "ticketKind", "kind")));
        ticket.setBizCategory(firstText(request.getBizCategory(), formText(formData, "bizCategory", "level1")));
        ticket.setBizTopic(firstText(request.getBizTopic(), formText(formData, "bizTopic", "level2")));
        ticket.setDistrict(firstText(request.getDistrict(), formText(formData, "district", "region")));
        ticket.setAccountNo(firstText(request.getAccountNo(), formText(formData, "accountNo")));
        ticket.setAssignDeptCode(firstText(request.getAssignDeptCode(), formText(formData, "assignDeptCode", "suggestedDeptCode")));
        ticket.setAssignDeptName(firstText(request.getAssignDeptName(), formText(formData, "assignDeptName", "suggestedDeptName")));
        String requestedPath = firstText(request.getHandlePath(), formText(formData, "handlePath"));
        if (!isBlank(requestedPath)) {
            ticket.setHandlePath(TicketHandlePaths.normalize(requestedPath));
        } else if ("formal".equalsIgnoreCase(ticket.getTicketKind())) {
            ticket.setHandlePath(TicketHandlePaths.resolveHandlePath(ticket.getAssignDeptName()));
        }
        // 管网管理部一律二级推送，禁止落入内部工单
        if (TicketHandlePaths.isPipeNetworkDept(ticket.getAssignDeptName())) {
            ticket.setHandlePath(TicketHandlePaths.SECONDARY);
            ticket.setCurrentNodeCode(null);
            ticket.setCurrentNodeName(null);
        } else if (TicketHandlePaths.isInternal(ticket.getHandlePath())) {
            ticket.setCurrentNodeCode("PENDING_SIGN");
            ticket.setCurrentNodeName(TicketHandlePaths.NODE_PENDING_SIGN);
            stageSupport.stampDispatch(ticket);
        }
        if (isBlank(ticket.getCallerNumber())) {
            ticket.setCallerNumber(formText(formData, "callerNumber", "contactPhone", "phone"));
        }
        Boolean outageHit = request.getOutageHit();
        if (outageHit == null) {
            Object raw = firstValue(formData, "outageHit", "hasOutage");
            if (raw instanceof Boolean bool) {
                outageHit = bool;
            } else if (raw != null) {
                String text = String.valueOf(raw).trim();
                outageHit = "1".equals(text) || "true".equalsIgnoreCase(text);
            }
        }
        ticket.setOutageHit(outageHit);
        ticket.setCallSource(resolveCallSource(request.getCallSource(), formData));
        ticket.setSourceRefNo(firstText(request.getSourceRefNo(), formText(formData, "sourceRefNo")));
        ticket.setCallReason(firstText(request.getCallReason(), formText(formData, "callReason", "issueDescription")));
        if (ticket.getTicketKind() == null || ticket.getTicketKind().isBlank()) {
            ticket.setTicketKind("simple");
        }
        if (ticket.getCallSource() == null || ticket.getCallSource().isBlank()) {
            ticket.setCallSource("USER");
        }
        if (isPriorityCallSource(ticket.getCallSource())) {
            if (ticket.getAuditStatus() == null || ticket.getAuditStatus().isBlank()) {
                ticket.setAuditStatus("PENDING");
            }
            if (ticket.getReturnStatus() == null || ticket.getReturnStatus().isBlank()) {
                ticket.setReturnStatus("NONE");
            }
        } else if (ticket.getAuditStatus() == null || ticket.getAuditStatus().isBlank()) {
            ticket.setAuditStatus("NONE");
            ticket.setReturnStatus("NONE");
        }
        String visitMode = firstText(request.getVisitMode(), formText(formData, "visitMode"));
        if (visitMode != null && !visitMode.isBlank()) {
            String normalized = visitMode.trim().toUpperCase();
            if ("AI".equals(normalized) || "MANUAL".equals(normalized) || "NONE".equals(normalized)) {
                ticket.setVisitMode(normalized);
            } else {
                ticket.setVisitMode("NONE");
            }
        }
        if (ticket.getVisitMode() == null || ticket.getVisitMode().isBlank()) {
            ticket.setVisitMode("NONE");
        }
        // 简易自动回访开启时：创建即落智能体（前端漏传 NONE 也补上）
        applySimpleAutoCallbackIfNeeded(ticket);
        ticket.setVisitStatus(visitStatusFromMode(ticket.getVisitMode()));
    }

    /** 兼容系统码与模板自定义文案（市政府/12345/媒体等） */
    private static boolean isPriorityCallSource(String callSource) {
        if (callSource == null || callSource.isBlank()) {
            return false;
        }
        String raw = callSource.trim();
        String upper = raw.toUpperCase();
        if ("GOV_12345".equals(upper) || "MEDIA".equals(upper)) {
            return true;
        }
        return raw.contains("12345")
            || raw.contains("媒体")
            || raw.contains("市政")
            || raw.contains("政府")
            || upper.contains("GOV")
            || upper.contains("MUNICIPAL")
            || upper.contains("GOVERNMENT");
    }

    private static boolean isGenericUserSource(String callSource) {
        if (callSource == null || callSource.isBlank()) {
            return true;
        }
        return "USER".equalsIgnoreCase(callSource.trim())
            || "用户".equals(callSource.trim())
            || "用户来电".equals(callSource.trim());
    }

    /**
     * 工单来源写入主表：优先政府/媒体等优先来源；避免表单已是「市政府」而 call_source 仍落成 USER。
     */
    private String resolveCallSource(String preferred, Map<String, Object> formData) {
        String fromReq = preferred == null ? "" : preferred.trim();
        String fromForm = formText(formData,
            "callSource", "sourceChannel", "ticketSource", "工单来源", "来源");
        if (isPriorityCallSource(fromForm) && (fromReq.isBlank() || isGenericUserSource(fromReq))) {
            return fromForm.trim();
        }
        if (!fromReq.isBlank()) {
            return fromReq;
        }
        if (fromForm != null && !fromForm.isBlank()) {
            return fromForm.trim();
        }
        if (formData != null) {
            for (Object value : formData.values()) {
                if (value == null) {
                    continue;
                }
                String text = String.valueOf(value).trim();
                if (isPriorityCallSource(text)) {
                    return text;
                }
            }
        }
        return "USER";
    }

    private String firstText(String preferred, String fallback) {
        if (preferred != null && !preferred.isBlank()) {
            return preferred.trim();
        }
        return fallback;
    }

    private String formText(Map<String, Object> formData, String... keys) {
        Object value = firstValue(formData, keys);
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() || "null".equalsIgnoreCase(text) ? null : text;
    }

    private Object firstValue(Map<String, Object> formData, String... keys) {
        for (String key : keys) {
            if (formData.containsKey(key) && formData.get(key) != null) {
                return formData.get(key);
            }
        }
        return null;
    }
}
