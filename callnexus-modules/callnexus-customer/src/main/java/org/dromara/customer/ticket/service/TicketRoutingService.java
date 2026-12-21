package org.dromara.customer.ticket.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.customer.form.domain.FormBusinessType;
import org.dromara.customer.form.mapper.FormTemplateMapper;
import org.dromara.customer.form.service.DynamicFormSubmissionService;
import org.dromara.customer.ticket.domain.Ticket;
import org.dromara.customer.ticket.domain.TicketStatus;
import org.dromara.customer.ticket.event.TicketInternalNoticeEvent;
import org.dromara.customer.ticket.event.TicketSampleRequested;
import org.dromara.customer.ticket.mapper.TicketMapper;
import org.dromara.customer.ticket.support.TicketHandlePaths;
import org.dromara.customer.water.service.WaterDistrictCatalog;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class TicketRoutingService {
    private final JdbcTemplate jdbc;
    private final DynamicFormSubmissionService forms;
    private final FormTemplateMapper templates;
    private final TicketMapper tickets;
    private final TicketApplicationService ticketService;
    private final TicketSampleIndexService sampleIndex;
    private final ApplicationEventPublisher events;
    @Value("${callnexus.ticket.sample.test.enabled:false}")
    private boolean sampleTestEnabled;

    public List<Department> departments() {
        return departments(tenant());
    }

    private List<Department> departments(String tenant) {
        return jdbc.query("""
            SELECT r.department_code, COALESCE(d.dept_name, r.department_name), r.enabled, r.topics, r.region,
                r.guidance, r.system_dept_id, IF(d.status = '0', 1, 0), r.external_department_code
            FROM cc_ticket_routing_department r
            LEFT JOIN sys_dept d ON d.tenant_id = r.tenant_id AND d.dept_id = r.system_dept_id AND d.del_flag = '0'
            WHERE r.tenant_id = ? ORDER BY r.department_code
            """, (rs, row) -> new Department(rs.getString(1), rs.getString(2), rs.getBoolean(3),
                rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getBoolean(8), rs.getString(9)), tenant);
    }

    public List<SystemDepartment> systemDepartments() {
        return jdbc.query("""
            SELECT dept_id, parent_id, dept_name FROM sys_dept
            WHERE tenant_id = ? AND del_flag = '0' AND status = '0'
            ORDER BY order_num, dept_id
            """, (rs, row) -> new SystemDepartment(rs.getString(1), rs.getString(2), rs.getString(3)), tenant());
    }

    @Transactional(rollbackFor = Exception.class)
    public void saveDepartment(Department department) {
        String tenant = tenant();
        Long deptId;
        try {
            deptId = Long.valueOf(department.systemDeptId());
        } catch (NumberFormatException exception) {
            throw new ServiceException("请选择系统部门");
        }
        boolean create = department.code() == null || department.code().isBlank();
        String code = create ? "SYS_DEPT_" + deptId : identifier(department.code(), "规则编码");
        String topics = bounded(department.topics(), 1000);
        String region = bounded(department.region(), 128);
        String guidance = bounded(department.guidance(), 2000);
        String externalCode = department.externalDepartmentCode() == null ? null : department.externalDepartmentCode().strip();
        if (externalCode != null && externalCode.isEmpty()) externalCode = null;
        if (externalCode != null && (externalCode.length() > 64 || externalCode.chars().anyMatch(Character::isISOControl))) {
            throw new ServiceException("第三方部门编码不合法");
        }
        try {
            if (create) {
                String name = requireActiveSystemDepartment(tenant, deptId);
                jdbc.update("""
                    INSERT INTO cc_ticket_routing_department
                        (tenant_id, department_code, department_name, enabled, topics, region, guidance, system_dept_id, external_department_code)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, tenant, code, name, department.enabled(), topics, region, guidance, deptId, externalCode);
                return;
            }
            List<DepartmentBinding> bindings = jdbc.query("""
                SELECT system_dept_id, department_name FROM cc_ticket_routing_department
                WHERE tenant_id = ? AND department_code = ? FOR UPDATE
                """, (rs, row) -> new DepartmentBinding(rs.getObject(1, Long.class), rs.getString(2)), tenant, code);
            if (bindings.isEmpty()) throw new ServiceException("转派规则不存在");
            DepartmentBinding binding = bindings.get(0);
            if (binding.id() != null && !binding.id().equals(deptId)) throw new ServiceException("已关联的系统部门不能更换，请停用旧规则后新建");
            String name = binding.id() == null ? requireActiveSystemDepartment(tenant, deptId) : binding.name();
            jdbc.update("""
                UPDATE cc_ticket_routing_department SET system_dept_id = ?, department_name = ?,
                    enabled = ?, topics = ?, region = ?, guidance = ?, external_department_code = ?
                WHERE tenant_id = ? AND department_code = ?
                """, deptId, name, department.enabled(), topics, region, guidance, externalCode, tenant, code);
        } catch (DuplicateKeyException exception) {
            throw new ServiceException("该系统部门已配置转派规则");
        }
    }

    private String requireActiveSystemDepartment(String tenant, Long id) {
        List<String> names = jdbc.queryForList("""
            SELECT dept_name FROM sys_dept WHERE tenant_id = ? AND dept_id = ? AND status = '0' AND del_flag = '0'
            """, String.class, tenant, id);
        if (names.isEmpty()) throw new ServiceException("系统部门不存在、已停用或不属于当前租户");
        return names.get(0);
    }

    private static final String CATEGORY_ELIGIBLE = """
        (p.category_field = '' AND COALESCE(t.source_type, '') <> 'AI_GUIDED'
          OR p.category_field <> '' AND EXISTS (
            SELECT 1 FROM cc_form_submission s
            WHERE s.tenant_id = t.tenant_id AND s.template_id = t.template_id
              AND s.business_type = 'TICKET' AND s.business_id = t.id AND s.deleted = 0
              AND JSON_CONTAINS(p.category_values_json,
                JSON_EXTRACT(s.form_data, CONCAT('$.', NULLIF(p.category_field, '')))) = 1))
        """;

    private static final String SCANNABLE_SOURCE = """
        (t.source_type IN ('AI_GUIDED', 'AI_REVIEW', 'AI_AUTO', 'AI_INTENT') OR (t.source_type = 'AI_WORKFLOW'
          AND EXISTS (SELECT 1 FROM cc_ai_workflow_execution e WHERE e.tenant_id = t.tenant_id
          AND e.business_call_id = t.source_call_id AND e.ai_agent_id = t.ai_agent_id
          AND e.channel_type <> 'TEST' AND e.ended_at >= t.create_time
          AND e.status IN ('COMPLETED','TRANSFERRED','FAILED','TERMINATED'))))
        """;

    public List<Policy> policies() {
        return jdbc.query("""
            SELECT template_id, enabled, topic_field, region_field, category_field, category_values_json,
                   reason_field, account_field, phone_field, auto_dispatch_enabled
            FROM cc_ticket_routing_policy WHERE tenant_id = ? ORDER BY template_id
            """, (rs, row) -> new Policy(rs.getString(1), rs.getBoolean(2), rs.getString(3), rs.getString(4),
                rs.getString(5), JsonUtils.parseArray(rs.getString(6), String.class),
                rs.getString(7), rs.getString(8), rs.getString(9), rs.getBoolean(10)), tenant());
    }

    public void savePolicy(Long id, Policy request) {
        String tenant = tenant();
        var template = templates.selectById(id);
        if (template == null || !tenant.equals(template.getTenantId()) || template.getBusinessType() != FormBusinessType.TICKET) {
            throw new ServiceException("工单模板不存在");
        }
        String topic = identifier(request.topicField(), "子主题字段编码");
        String region = bounded(request.regionField(), 64);
        if (!region.isEmpty()) identifier(region, "片区字段编码");
        String category = bounded(request.categoryField(), 64);
        String reason = optionalIdentifier(request.reasonField(), "问题描述字段编码");
        String account = optionalIdentifier(request.accountField(), "户号字段编码");
        String phone = optionalIdentifier(request.phoneField(), "联系电话字段编码");
        List<String> values = request.categoryValues() == null ? List.of() : request.categoryValues().stream().distinct().toList();
        if (!category.isEmpty()) {
            identifier(category, "工单类别字段编码");
            List<String> allowed = jdbc.queryForList("""
                SELECT o.option_value FROM cc_form_field f JOIN cc_form_field_option o
                  ON o.tenant_id = f.tenant_id AND o.field_id = f.id
                WHERE f.tenant_id = ? AND f.template_id = ? AND f.field_code = ? AND f.field_type = 'SELECT'
                  AND f.enabled = 1 AND f.deleted = 0 AND o.enabled = 1 AND o.deleted = 0
                """, String.class, tenant, id, category);
            if (values.isEmpty() || !allowed.containsAll(values)) throw new ServiceException("请选择有效的推荐类别");
        } else if (!values.isEmpty()) {
            throw new ServiceException("请先选择工单类别字段");
        }
        boolean autoDispatch = request.enabled() && Boolean.TRUE.equals(request.autoDispatchEnabled());
        if (autoDispatch && category.isEmpty()) throw new ServiceException("自动派单须明确选择允许推荐的工单类别");
        jdbc.update("""
            INSERT INTO cc_ticket_routing_policy
                (tenant_id, template_id, enabled, topic_field, region_field, category_field, category_values_json,
                 reason_field, account_field, phone_field, enabled_since, auto_dispatch_enabled, auto_dispatch_since)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP(3), ?, IF(?, CURRENT_TIMESTAMP(3), NULL))
            ON DUPLICATE KEY UPDATE enabled_since = IF(enabled = 0 AND VALUES(enabled) = 1, CURRENT_TIMESTAMP(3), enabled_since),
                auto_dispatch_since = IF(VALUES(auto_dispatch_enabled) = 0, NULL,
                    IF(auto_dispatch_enabled = 0, VALUES(auto_dispatch_since), auto_dispatch_since)),
                auto_dispatch_enabled = VALUES(auto_dispatch_enabled),
                enabled = VALUES(enabled), topic_field = VALUES(topic_field), region_field = VALUES(region_field),
                category_field = VALUES(category_field), category_values_json = VALUES(category_values_json),
                reason_field = VALUES(reason_field), account_field = VALUES(account_field), phone_field = VALUES(phone_field)
            """, tenant, id, request.enabled(), topic, region, category, JsonUtils.toJsonString(values), reason, account, phone,
            autoDispatch, autoDispatch);
    }

    public ResultView result(Long id) {
        var ticket = ticketService.get(id);
        String tenant = tenant();
        var rows = jdbc.query("""
            SELECT recommended_code, candidates_json, reason, confirmed_code, confirmed_name, auto_dispatch_state
            FROM cc_ticket_routing_result WHERE tenant_id = ? AND ticket_id = ?
            """, (rs, row) -> {
                var view = new ResultView(rs.getString(1), JsonUtils.parseArray(rs.getString(2), Candidate.class),
                    rs.getString(3), rs.getString(4), rs.getString(5));
                view.setAutoDispatchState(rs.getString(6));
                return view;
            }, tenant, id);
        boolean configured = configured(tenant, id);
        ResultView result = rows.isEmpty() ? new ResultView(null, List.of(), null, null, null) : rows.get(0);
        boolean autoPending = "SENDING".equals(result.autoDispatchState) || "VERIFY_REQUIRED".equals(result.autoDispatchState);
        result.setCanConfirm(configured && ticket.getTicketStatus() == TicketStatus.OPEN && !autoPending);
        result.setCanRefresh(configured && ticket.getTicketStatus() == TicketStatus.OPEN && !autoPending
            && formal(ticket.getTicketKind()) && blank(ticket.getExternalTicketNo()));
        result.setCanTestSample(sampleTestEnabled && result.canRefresh);
        if (!configured || !formal(ticket.getTicketKind())) {
            result.state = RoutingState.NOT_ELIGIBLE;
            result.recommendedCode = null;
            result.candidates = List.of();
            result.reason = !formal(ticket.getTicketKind()) ? "仅正式工单参与转派推荐"
                : ticket.getTemplateId() == null ? "工单未关联表单模板"
                : "未命中已启用的模板转派策略，请检查策略开关及工单类别";
        } else if (blank(result.reason) || "人工确认".equals(result.reason)) {
            if (!result.canRefresh) {
                result.state = RoutingState.NOT_ELIGIBLE;
                result.reason = "工单已推送或不在待处理状态，未执行推荐";
            } else if (eligibleForScan(tenant, id)) {
                result.state = RoutingState.PENDING;
                result.reason = "后台尚未生成推荐，可以等待下一次扫描或点击重新推荐";
            } else {
                result.state = RoutingState.MANUAL_REQUIRED;
                result.reason = "不在自动扫描范围内：工单来源、建单时间或流程结束条件未满足，可以手动重新推荐";
            }
        } else {
            result.state = completedState(result.recommendedCode, result.reason);
        }
        var activeDepartments = departments(tenant).stream().filter(Department::available).toList();
        Map<String, String> active = activeDepartments.stream()
            .collect(java.util.stream.Collectors.toMap(Department::code, Department::name));
        if (result.recommendedCode != null && !active.containsKey(result.recommendedCode)) {
            result.recommendedCode = null;
            if (result.state == RoutingState.RECOMMENDED) result.state = RoutingState.NO_MATCH;
            result.reason = "原建议部门已停用或未关联，待人工核验补齐";
        }
        result.candidates = result.candidates.stream().filter(candidate -> active.containsKey(candidate.code()))
            .map(candidate -> new Candidate(candidate.code(), active.get(candidate.code()), candidate.score(), candidate.reason(),
                candidate.sampleSimilarity(), candidate.sampleSourceKey(), candidate.sampleVersion())).limit(5).toList();
        result.setSamplePreviews(samplePreviews(tenant, ticket.getTemplateId(), result.candidates, activeDepartments));
        result.setDepartments(configured ? active.entrySet().stream().sorted(Map.Entry.comparingByKey())
            .map(entry -> new DepartmentChoice(entry.getKey(), entry.getValue())).toList() : List.of());
        return result;
    }

    private boolean eligibleForScan(String tenant, Long id) {
        return !jdbc.queryForList("""
            SELECT t.id FROM cc_ticket t JOIN cc_ticket_routing_policy p
              ON p.tenant_id = t.tenant_id AND p.template_id = t.template_id
            WHERE t.tenant_id = ? AND t.id = ? AND t.create_time >= p.enabled_since AND %s
            """.formatted(SCANNABLE_SOURCE), Long.class, tenant, id).isEmpty();
    }

    static RoutingState completedState(String code, String reason) {
        if (!blank(code)) return RoutingState.RECOMMENDED;
        if (reason.startsWith("样本检索暂不可用")) return RoutingState.SEARCH_FAILED;
        if (reason.startsWith("样本索引未开启") || reason.startsWith("索引等待")
            || reason.startsWith("默认向量模型或服务商已变更")) return RoutingState.INDEX_NOT_READY;
        if (reason.startsWith("缺少工单内容")) return RoutingState.NO_CONTENT;
        return RoutingState.NO_MATCH;
    }

    private Map<String, SamplePreview> samplePreviews(String tenant, Long templateId, List<Candidate> candidates,
                                                       List<Department> departments) {
        var keys = candidates.stream().map(Candidate::sampleSourceKey)
            .filter(java.util.Objects::nonNull).filter(key -> !key.isBlank()).distinct().toList();
        if (templateId == null || keys.isEmpty()) return Map.of();

        var parameters = new java.util.ArrayList<Object>(List.of(tenant, templateId));
        parameters.addAll(keys);
        var samples = new HashMap<String, SampleText>();
        jdbc.query("""
            SELECT source_key, sample_text, version, department_id FROM cc_ticket_sample
            WHERE tenant_id = ? AND template_id = ? AND classification_approved = 1
              AND department_approved = 1 AND withdrawn = 0 AND source_key IN (
            """ + String.join(",", java.util.Collections.nCopies(keys.size(), "?")) + ")",
            rs -> {
                samples.put(rs.getString("source_key"), new SampleText(rs.getString("sample_text"),
                    rs.getInt("version"), rs.getString("department_id")));
            }, parameters.toArray());
        var deptIds = departments.stream()
            .collect(java.util.stream.Collectors.toMap(Department::code, Department::systemDeptId));
        var previews = new HashMap<String, SamplePreview>();
        for (Candidate candidate : candidates) {
            SampleText sample = samples.get(candidate.sampleSourceKey());
            SamplePreview preview = visibleSample(candidate, sample, deptIds.get(candidate.code()));
            if (preview != null) previews.put(candidate.code(), preview);
        }
        return previews;
    }

    static SamplePreview visibleSample(Candidate candidate, SampleText sample, String departmentId) {
        if (sample == null || departmentId == null || !departmentId.equals(sample.departmentId())
            || candidate.sampleVersion() != null && candidate.sampleVersion() != sample.version()) return null;
        return new SamplePreview(TicketSampleIndexService.embeddingText(sample.text()), candidate.sampleVersion() == null);
    }

    @Transactional(rollbackFor = Exception.class)
    public void confirm(Long ticketId, String rawCode) {
        String tenant = tenant();
        var ticket = tickets.selectDataScopeById(ticketId);
        if (ticket == null || !tenant.equals(ticket.getTenantId()) || ticket.getTicketStatus() != TicketStatus.OPEN
            || !configured(tenant, ticketId)) throw new ServiceException("当前工单不可确认转派部门");
        String code = identifier(rawCode, "部门编码");
        List<Map<String, Object>> deptRows = jdbc.queryForList("""
            SELECT CAST(r.system_dept_id AS CHAR) AS system_dept_id, d.dept_name AS dept_name
            FROM cc_ticket_routing_department r
            JOIN sys_dept d ON d.tenant_id = r.tenant_id AND d.dept_id = r.system_dept_id
            WHERE r.tenant_id = ? AND r.department_code = ? AND r.enabled = 1 AND d.status = '0' AND d.del_flag = '0' FOR UPDATE
            """, tenant, code);
        if (deptRows.isEmpty()) throw new ServiceException("转派部门不存在或已停用");
        String systemDeptId = String.valueOf(deptRows.get(0).get("system_dept_id")).trim();
        String deptName = String.valueOf(deptRows.get(0).get("dept_name")).trim();
        if (systemDeptId.isEmpty() || "null".equalsIgnoreCase(systemDeptId) || deptName.isEmpty()) {
            throw new ServiceException("转派部门未关联有效系统部门");
        }
        // Serialize with workflow submission or closing, then recheck the ticket status before writing.
        List<String> statuses = jdbc.queryForList("""
            SELECT ticket_status FROM cc_ticket WHERE tenant_id = ? AND id = ? AND deleted = 0 FOR UPDATE
            """, String.class, tenant, ticketId);
        if (!statuses.equals(List.of("OPEN"))) throw new ServiceException("当前工单已不处于待处理状态");
        if (!jdbc.queryForList("""
            SELECT ticket_id FROM cc_ticket_routing_result WHERE tenant_id = ? AND ticket_id = ?
                AND auto_dispatch_state IN ('SENDING', 'VERIFY_REQUIRED') FOR UPDATE
            """, Long.class, tenant, ticketId).isEmpty()) throw new ServiceException("自动派单结果未确认，请先核对第三方状态");
        jdbc.update("""
            INSERT INTO cc_ticket_routing_result
                (tenant_id, ticket_id, candidates_json, reason, confirmed_code, confirmed_name, confirmed_by, confirmed_at)
            VALUES (?, ?, JSON_ARRAY(), '人工确认', ?, ?, ?, CURRENT_TIMESTAMP(3))
            ON DUPLICATE KEY UPDATE confirmed_code = VALUES(confirmed_code), confirmed_name = VALUES(confirmed_name),
                confirmed_by = VALUES(confirmed_by), confirmed_at = VALUES(confirmed_at)
            """, tenant, ticketId, code, deptName, LoginHelper.getUserId());

        // Sync ticket assign fields used by internal SIGN/claim (routing_result alone is not enough)
        String handlePath = TicketHandlePaths.resolveHandlePath(deptName);
        String oldAssignCode = ticket.getAssignDeptCode() == null ? "" : ticket.getAssignDeptCode().trim();
        boolean deptChanged = !systemDeptId.equals(oldAssignCode);
        if (TicketHandlePaths.isInternal(handlePath)) {
            jdbc.update("""
                UPDATE cc_ticket SET
                  assign_dept_code = ?, assign_dept_name = ?, handle_path = ?,
                  current_node_code = 'PENDING_SIGN', current_node_name = ?,
                  claim_user_id = NULL, claim_user_name = NULL, claim_at = NULL,
                  sign_person = NULL, sign_time = NULL,
                  assign_time = NULL, internal_handler_id = NULL, internal_handler_name = NULL,
                  responsible_phone = NULL
                WHERE tenant_id = ? AND id = ? AND deleted = 0
                """, systemDeptId, deptName, handlePath, TicketHandlePaths.NODE_PENDING_SIGN, tenant, ticketId);
            if (deptChanged || oldAssignCode.isEmpty()) {
                events.publishEvent(new TicketInternalNoticeEvent(
                    TicketInternalNoticeEvent.ASSIGN_DEPT,
                    ticketId,
                    ticket.getTicketNo(),
                    systemDeptId,
                    deptName,
                    null,
                    null,
                    LoginHelper.getUserId()
                ));
            }
        } else {
            // 管网/二级：只走二级推送，清空内部签收·派工·进场等节点
            jdbc.update("""
                UPDATE cc_ticket SET
                  assign_dept_code = ?, assign_dept_name = ?, handle_path = ?,
                  current_node_code = NULL, current_node_name = NULL,
                  claim_user_id = NULL, claim_user_name = NULL, claim_at = NULL,
                  sign_person = NULL, sign_time = NULL,
                  assign_time = NULL, internal_handler_id = NULL, internal_handler_name = NULL,
                  responsible_phone = NULL,
                  expected_arrival_at = NULL, expected_arrival_system_at = NULL,
                  arrival_at = NULL, actual_arrival_system_at = NULL,
                  arrival_note = NULL, arrival_attachments = NULL, skip_arrival = 0,
                  event_cause = NULL, handle_measure = NULL, handle_result = NULL,
                  handle_attachments = NULL, report_time = NULL, reporter_name = NULL
                WHERE tenant_id = ? AND id = ? AND deleted = 0
                """, systemDeptId, deptName, handlePath, tenant, ticketId);
        }
    }

    private boolean configured(String tenant, Long ticketId) {
        return !jdbc.queryForList("""
            SELECT t.id FROM cc_ticket t JOIN cc_ticket_routing_policy p
              ON p.tenant_id = t.tenant_id AND p.template_id = t.template_id
            WHERE t.tenant_id = ? AND t.id = ? AND t.deleted = 0 AND p.enabled = 1 AND %s
            """.formatted(CATEGORY_ELIGIBLE), Long.class, tenant, ticketId).isEmpty();
    }

    public record AiDraftTicketCreated(Long ticketId) { }

    @TransactionalEventListener
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void recommendNewDraftTicket(AiDraftTicketCreated event) {
        try {
            var items = jdbc.query("""
                SELECT t.tenant_id, t.id, p.topic_field, p.region_field, t.template_id, p.category_field,
                    t.call_reason, t.caller_number, t.account_no
                FROM cc_ticket t JOIN cc_ticket_routing_policy p
                  ON p.tenant_id = t.tenant_id AND p.template_id = t.template_id
                WHERE t.tenant_id = ? AND t.id = ? AND t.deleted = 0 AND t.ticket_status = 'OPEN'
                    AND t.ticket_kind = 'formal' AND COALESCE(t.external_ticket_no, '') = ''
                    AND p.enabled = 1 AND t.create_time >= p.enabled_since AND p.auto_dispatch_enabled = 0
                    AND NOT EXISTS (SELECT 1 FROM cc_ticket_routing_result r WHERE r.tenant_id = t.tenant_id AND r.ticket_id = t.id)
                    AND %s
                """.formatted(CATEGORY_ELIGIBLE), (rs, row) -> pending(rs), tenant(), event.ticketId());
            if (!items.isEmpty()) recommend(items.get(0), false, true);
        } catch (RuntimeException exception) {
            log.warn("草稿转工单即时推荐未完成，ticketId={}，error={}", event.ticketId(), exception.getClass().getSimpleName());
        }
    }

    @Scheduled(fixedDelay = 10000, initialDelay = 15000)
    public void recommendFinishedTickets() {
        // Only the internal scanner crosses tenants; form reads run in the ticket's tenant.
        List<Pending> pending;
        try {
            pending = jdbc.query("""
                SELECT t.tenant_id, t.id, p.topic_field, p.region_field, t.template_id, p.category_field,
                    t.call_reason, t.caller_number, t.account_no
                FROM cc_ticket_routing_policy p JOIN cc_ticket t
                  ON t.tenant_id = p.tenant_id AND t.template_id = p.template_id
                WHERE p.enabled = 1 AND t.create_time >= p.enabled_since AND t.deleted = 0
                  AND t.ticket_status = 'OPEN' AND COALESCE(NULLIF(t.ticket_kind, ''), 'formal') = 'formal' AND %s
                  AND NOT EXISTS (SELECT 1 FROM cc_ticket_routing_result r WHERE r.tenant_id = t.tenant_id AND r.ticket_id = t.id)
                  AND (t.external_ticket_no IS NULL OR t.external_ticket_no = '') AND %s
                ORDER BY t.create_time, t.id LIMIT 20
                """.formatted(CATEGORY_ELIGIBLE, SCANNABLE_SOURCE), (rs, row) -> pending(rs));
        } catch (RuntimeException exception) {
            log.warn("工单转派建议扫描失败: {}", exception.getClass().getSimpleName());
            return;
        }
        for (Pending item : pending) {
            try {
                TenantHelper.dynamic(item.tenant(), () -> recommend(item, false));
            } catch (RuntimeException exception) {
                log.warn("生成工单转派建议失败, ticketId={}, error={}", item.ticketId(), exception.getClass().getSimpleName());
            }
        }
    }

    public ResultView refresh(Long ticketId) {
        var ticket = ticketService.get(ticketId);
        if (ticket.getTicketStatus() != TicketStatus.OPEN || !formal(ticket.getTicketKind()) || !blank(ticket.getExternalTicketNo())) {
            throw new ServiceException("仅未推送的待处理正式工单可以重新推荐");
        }
        var pending = jdbc.query("""
            SELECT t.tenant_id, t.id, p.topic_field, p.region_field, t.template_id, p.category_field,
                t.call_reason, t.caller_number, t.account_no
            FROM cc_ticket t JOIN cc_ticket_routing_policy p
              ON p.tenant_id = t.tenant_id AND p.template_id = t.template_id
            WHERE t.tenant_id = ? AND t.id = ? AND p.enabled = 1 AND t.deleted = 0 AND %s
            """.formatted(CATEGORY_ELIGIBLE), (rs, row) -> pending(rs), tenant(), ticketId);
        if (pending.isEmpty()) throw new ServiceException("该工单不在已启用的推荐范围内");
        SearchInputs inputs = recommend(pending.get(0), true, false);
        ResultView view = result(ticketId);
        view.setSearchInputs(inputs);
        return view;
    }

    private static boolean formal(String kind) {
        return blank(kind) || "formal".equals(kind);
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static Pending pending(java.sql.ResultSet row) throws java.sql.SQLException {
        return new Pending(row.getString(1), row.getLong(2), row.getString(3), row.getString(4), row.getLong(5),
            row.getString(6), row.getString(7), row.getString(8), row.getString(9));
    }

    private void recommend(Pending item, boolean refresh) {
        recommend(item, refresh, false);
    }

    private SearchInputs recommend(Pending item, boolean refresh, boolean immediate) {
        Map<String, Object> data = forms.getFormData(FormBusinessType.TICKET, item.ticketId());
        String topic = field(data, item.topicField());
        String regionValue = field(data, item.regionField());
        String region = routingRegion(item.tenant(), item.templateId(), item.regionField(), regionValue);
        String text = searchText(item, data);
        String category = field(data, item.categoryField());
        var analysis = analyzeSamples(departments(item.tenant()), item.templateId(), text, category, topic, region, item.topicField());
        Recommendation recommendation = analysis.recommendation();
        validateManualRefresh(refresh || immediate, recommendation);
        jdbc.update("""
            INSERT INTO cc_ticket_routing_result (tenant_id, ticket_id, recommended_code, candidates_json, reason)
            SELECT t.tenant_id, t.id, ?, ?, ?
            FROM cc_ticket t JOIN cc_ticket_routing_policy p ON p.tenant_id = t.tenant_id AND p.template_id = t.template_id
            WHERE t.tenant_id = ? AND t.id = ? AND t.deleted = 0 AND t.ticket_status = 'OPEN' AND p.enabled = 1
                AND COALESCE(NULLIF(t.ticket_kind, ''), 'formal') = 'formal'
                AND p.topic_field = ? AND p.region_field = ? AND p.category_field = ?
                AND (t.external_ticket_no IS NULL OR t.external_ticket_no = '')
                AND (? OR t.create_time >= p.enabled_since)
                AND (NOT ? OR p.auto_dispatch_enabled = 0)
                AND %s
            ON DUPLICATE KEY UPDATE
                recommended_code = IF(?, VALUES(recommended_code), cc_ticket_routing_result.recommended_code),
                candidates_json = IF(?, VALUES(candidates_json), cc_ticket_routing_result.candidates_json),
                reason = IF(?, VALUES(reason), cc_ticket_routing_result.reason)
            """.formatted(CATEGORY_ELIGIBLE), recommendation.code(), JsonUtils.toJsonString(recommendation.candidates()), recommendation.reason(),
            item.tenant(), item.ticketId(), item.topicField(), item.regionField(), item.categoryField(), refresh, immediate, refresh, refresh, refresh);
        if (!refresh && !immediate && !category.isBlank() && !topic.isBlank() && !analysis.broader()
            && automaticRegionAllowed(item.regionField(), region) && automaticEvidence(recommendation)) {
            events.publishEvent(new AutoDispatchRequested(item.tenant(), item.ticketId(), recommendation.code(),
                JsonUtils.toJsonString(recommendation.candidates())));
        }
        return new SearchInputs(String.valueOf(item.templateId()), category, topic, region, regionValue);
    }

    public record SearchInputs(String templateId, String category, String topic, String region, String regionValue) { }

    private String routingRegion(String tenant, Long templateId, String field, String value) {
        if (blank(field) || blank(value)) return WaterDistrictCatalog.exactRoutingRegion(value);
        if (otherRegion(value)) return "其他";
        var labels = jdbc.queryForList("""
            SELECT DISTINCT o.option_label FROM cc_form_field f
            JOIN cc_form_field_option o ON o.tenant_id = f.tenant_id AND o.field_id = f.id
            WHERE f.tenant_id = ? AND f.template_id = ? AND f.field_code = ? AND f.enabled = 1 AND f.deleted = 0
                AND o.enabled = 1 AND o.deleted = 0 AND o.option_value = ?
            """, String.class, tenant, templateId, field, value);
        return WaterDistrictCatalog.exactRoutingRegion(labels.size() == 1 ? labels.get(0) : value);
    }

    static void validateManualRefresh(boolean refresh, Recommendation recommendation) {
        if (refresh && completedState(recommendation.code(), recommendation.reason()) == RoutingState.SEARCH_FAILED) {
            throw new ServiceException("样本检索失败，本次未更新原推荐，请稍后重试");
        }
    }

    static boolean automaticEvidence(Recommendation recommendation) {
        if (recommendation.code() == null || recommendation.candidates().isEmpty()) return false;
        var best = recommendation.candidates().get(0);
        if (!recommendation.code().equals(best.code()) || best.sampleSimilarity() == null
            || !Double.isFinite(best.sampleSimilarity()) || best.sampleSimilarity() < 0.90) return false;
        return recommendation.candidates().stream().skip(1).allMatch(c -> c.sampleSimilarity() != null
            && best.sampleSimilarity() - c.sampleSimilarity() >= 0.05 - 1e-9);
    }

    public record AutoDispatchRequested(String tenant, Long ticketId, String departmentCode, String candidatesJson) { }

    private String searchText(Pending item, Map<String, Object> data) {
        String reasonField = jdbc.query("""
            SELECT reason_field FROM cc_ticket_routing_policy
            WHERE tenant_id = ? AND template_id = ? LIMIT 1
            """, (rs, row) -> rs.getString(1), item.tenant(), item.templateId()).stream().findFirst().orElse("");
        String content = "";
        if (reasonField != null && !reasonField.isBlank()) {
            content = field(data, reasonField.trim());
        }
        if (content.isBlank()) {
            content = item.callReason() == null ? "" : item.callReason();
        }
        return productionSearchText(content, item.callerNumber(), item.accountNo());
    }

    @TransactionalEventListener(fallbackExecution = true)
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void onTicketResolved(TicketSampleRequested event) {
        if (blank(event.tenantId()) || event.ticketId() == null) return;
        try {
            TenantHelper.dynamic(event.tenantId(), () -> captureResolvedSample(tickets.selectById(event.ticketId())));
        } catch (RuntimeException exception) {
            log.warn("已办结工单回流失败，ticketId={}", event.ticketId(), exception);
        }
    }

    void captureResolvedSample(Ticket ticket) {
        if (ticket == null || ticket.getTemplateId() == null || ticket.getResolvedAt() == null
            || !tenant().equals(ticket.getTenantId()) || (ticket.getTicketStatus() != TicketStatus.RESOLVED
            && ticket.getTicketStatus() != TicketStatus.CLOSED)) return;
        String kind = ticket.getTicketKind();
        if ("simple".equals(kind) || "feedback".equals(kind)) {
            captureSample(ticket, "SIMPLE:" + ticket.getId(), "", null);
            return;
        }
        if (!formal(kind)) return;
        boolean internal = TicketHandlePaths.isInternal(ticket.getHandlePath());
        String name = ticket.getAssignDeptName();
        String code = ticket.getAssignDeptCode();
        if (!internal) {
            var finalNames = jdbc.queryForList("""
                SELECT COALESCE(NULLIF(TRIM(sign_dept), ''), TRIM(assign_dept), '')
                FROM cc_water_ticket_dispatch WHERE tenant_id = ? AND ticket_id = ? AND deleted = 0
                ORDER BY id DESC LIMIT 1
                """, String.class, ticket.getTenantId(), ticket.getId());
            if (!finalNames.isEmpty() && !blank(finalNames.get(0)) && !finalNames.get(0).equals(name)) {
                name = finalNames.get(0);
                code = null; // 改派后不沿用原部门编码
            }
        }
        List<Long> ids = List.of();
        if (!blank(code)) {
            ids = internal ? jdbc.queryForList("""
                SELECT dept_id FROM sys_dept WHERE tenant_id = ? AND CAST(dept_id AS CHAR) = ?
                    AND del_flag = '0' AND status = '0'
                """, Long.class, ticket.getTenantId(), code)
                : jdbc.queryForList("""
                SELECT DISTINCT d.dept_id FROM cc_ticket_routing_department r
                JOIN sys_dept d ON d.tenant_id = r.tenant_id AND d.dept_id = r.system_dept_id
                WHERE r.tenant_id = ? AND r.external_department_code = ? AND d.del_flag = '0' AND d.status = '0'
                LIMIT 2
                """, Long.class, ticket.getTenantId(), code);
        }
        if (ids.isEmpty() && !blank(name)) {
            ids = jdbc.queryForList("""
                SELECT dept_id FROM sys_dept WHERE tenant_id = ? AND dept_name = ?
                    AND del_flag = '0' AND status = '0' LIMIT 2
                """, Long.class, ticket.getTenantId(), name);
        }
        captureSample(ticket, "TICKET:" + ticket.getId(), blank(name) ? code : name, ids.size() == 1 ? ids.get(0) : null);
    }

    public String testSample(Long ticketId, String rawCode) {
        if (!sampleTestEnabled) throw new ServiceException("未启用测试样本回流");
        String tenant = tenant();
        var ticket = tickets.selectDataScopeById(ticketId);
        if (ticket == null || !tenant.equals(ticket.getTenantId()) || ticket.getTicketStatus() != TicketStatus.OPEN
            || !formal(ticket.getTicketKind()) || !blank(ticket.getExternalTicketNo()) || !configured(tenant, ticketId)) {
            throw new ServiceException("仅符合转派策略的未推送待处理正式工单可测试");
        }
        String code = identifier(rawCode, "部门编码");
        var department = departments(tenant).stream()
            .filter(item -> item.available() && code.equals(item.code())).findFirst()
            .orElseThrow(() -> new ServiceException("请选择已启用且关联了系统部门的转派部门"));
        String sourceKey = "TEST_TICKET:" + ticketId;
        if (!captureSample(ticket, sourceKey, department.name(), Long.valueOf(department.systemDeptId()))) {
            throw new ServiceException("请先为模板配置类别和主题字段，并填写工单内容");
        }
        return sourceKey;
    }

    private boolean captureSample(Ticket ticket, String sourceKey, String departmentName, Long departmentId) {
        var rows = jdbc.query("""
            SELECT t.tenant_id, t.id, p.topic_field, p.region_field, t.template_id, p.category_field,
                t.call_reason, t.caller_number, t.account_no
            FROM cc_ticket t JOIN cc_ticket_routing_policy p
              ON p.tenant_id = t.tenant_id AND p.template_id = t.template_id
            WHERE t.tenant_id = ? AND t.id = ? AND t.deleted = 0 AND p.enabled = 1
                AND p.category_field <> '' AND p.topic_field <> ''
            """, (rs, row) -> pending(rs), ticket.getTenantId(), ticket.getId());
        if (rows.isEmpty()) return false;
        Pending item = rows.get(0);
        Map<String, Object> data = forms.getFormData(FormBusinessType.TICKET, item.ticketId());
        String content = searchText(item, data);
        if (content.isBlank()) return false;
        String category = bounded(field(data, item.categoryField()), 64);
        String topic = bounded(field(data, item.topicField()), 64);
        String department = bounded(departmentName, 128);
        String region = bounded(routingRegion(item.tenant(), item.templateId(), item.regionField(), field(data, item.regionField())), 128);
        // 旧派单样本可在办结时纠正；重复回调不改版本，人工编辑、已审核及撤回的样本不覆盖。
        if (!sourceKey.startsWith("TEST_TICKET:")) {
            int changed = jdbc.update("""
                UPDATE cc_ticket_sample SET original_category=?, original_topic=?, original_department=?, region=?,
                    sample_text=?, category_value=NULLIF(?, ''), topic_value=NULLIF(?, ''), department_id=?, version=version+1
                WHERE tenant_id=? AND source_key=? AND template_id=? AND category_field=? AND topic_field=?
                    AND withdrawn=0 AND classification_approved=0 AND department_approved=0
                    AND NOT EXISTS (SELECT 1 FROM cc_ticket_sample_revision r
                        WHERE r.tenant_id=cc_ticket_sample.tenant_id AND r.sample_id=cc_ticket_sample.id)
                    AND NOT (original_category=? AND original_topic=? AND original_department=? AND region=?
                        AND sample_text=? AND department_id <=> ?)
                """, category, topic, department, region, content, category, topic, departmentId,
                item.tenant(), sourceKey, item.templateId(), item.categoryField(), item.topicField(),
                category, topic, department, region, content, departmentId);
            if (changed > 0) return true;
        }
        jdbc.update("""
            INSERT INTO cc_ticket_sample (tenant_id, source_key, template_id, category_field, topic_field,
                original_category, original_topic, original_department, region, sample_text,
                category_value, topic_value, department_id)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE id = cc_ticket_sample.id
            """, item.tenant(), sourceKey, item.templateId(), item.categoryField(), item.topicField(),
            category, topic, department, region,
            content, category.isBlank() ? null : category,
            topic.isBlank() ? null : topic, departmentId);
        return true;
    }

    static String productionSearchText(String content, String callerNumber, String accountNo) {
        for (String value : new String[]{callerNumber, accountNo}) {
            if (value != null && !value.isBlank()) content = content.replace(value.strip(), "[已遮蔽]");
        }
        return bounded(TicketSampleIndexService.embeddingText(content), 1500);
    }

    static Recommendation rankProduction(List<Department> departments, String topic, String region,
                                         TicketSampleIndexService.Search search) {
        return rankProduction(departments, topic, region, search, topic.isBlank(), "");
    }

    static Recommendation rankProduction(List<Department> departments, String topic, String region,
                                                 TicketSampleIndexService.Search search, boolean allowRelatedTopics, String text) {
        var bestByDepartment = new HashMap<String, TicketSampleIndexService.Evidence>();
        for (var sample : search.evidence()) {
            if (sample.departmentId() == null || !Double.isFinite(sample.similarity()) || sample.similarity() <= 0
                || !allowRelatedTopics && !topic.equals(sample.topic()) || !compatibleRegion(region, sample.region())) continue;
            bestByDepartment.merge(sample.departmentId(), sample, (a, b) -> a.similarity() >= b.similarity() ? a : b);
        }
        var bestByCode = new HashMap<String, Candidate>();
        var guidanceMatches = new HashSet<String>();
        for (var department : departments) {
            if (!department.available() || !compatibleRegion(region, department.region())) continue;
            var sample = bestByDepartment.get(department.systemDeptId());
            if (sample == null) continue;
            boolean topicMatch = Arrays.stream(department.topics().split("\\R")).map(String::trim).anyMatch(topic::equals);
            boolean regionMatch = sameRegion(region, department.region());
            String guidance = matchedGuidance(department.guidance(), text);
            if (guidance != null) guidanceMatches.add(department.code());
            int score = (int) Math.round(Math.min(sample.similarity(), 1.0) * 90) + (regionMatch ? 6 : 0) + (topicMatch ? 4 : 0);
            String reason = "已审核样本命中" + (regionMatch ? "；片区规则匹配" : "") + (topicMatch ? "；子主题规则匹配" : "")
                + (otherRegion(region) ? "；工单片区待核实，未按片区筛选，仅供人工参考" : "")
                + (topic.isBlank() ? "；未填写子主题，按工单内容匹配" : !topic.equals(sample.topic()) ? "；按内容跨子主题匹配" : "")
                + (sample.similarity() < 0.75 ? "；样本相似度偏低，建议人工核对" : "")
                + (guidance == null ? "" : "；部门处理说明命中：" + guidance);
            var candidate = new Candidate(department.code(), department.name(), score, reason,
                sample.similarity(), sample.sourceKey(), sample.sampleVersion());
            bestByCode.merge(department.systemDeptId(), candidate,
                (a, b) -> a.score() > b.score() || a.score() == b.score() && a.code().compareTo(b.code()) < 0 ? a : b);
        }
        var candidates = bestByCode.values().stream().sorted(Comparator
            .comparingDouble((Candidate c) -> c.sampleSimilarity() + (guidanceMatches.contains(c.code()) ? 0.02 : 0)).reversed()
            .thenComparing(Comparator.comparingDouble(Candidate::sampleSimilarity).reversed())
            .thenComparing(Comparator.comparingInt(Candidate::score).reversed())
            .thenComparing(Candidate::code)).limit(5).toList();
        if (candidates.isEmpty()) {
            String reason = search.evidence().isEmpty() ? search.message() : otherRegion(region)
                ? "未找到已确认且关联有效转派部门的样本"
                : "未找到满足相似度及片区条件的部门样本";
            var idsByCode = new HashMap<String, String>();
            departments.forEach(department -> idsByCode.put(department.code(), department.systemDeptId()));
            var seen = new HashSet<String>();
            var ruleHints = ruleCandidates(departments, topic, region).stream()
                .filter(candidate -> seen.add(idsByCode.get(candidate.code()))).limit(5).toList();
            return new Recommendation(null, ruleHints, reason + "；待人工核验补齐");
        }
        Candidate first = candidates.get(0);
        return new Recommendation(first.code(), candidates, first.reason());
    }

    static String matchedGuidance(String guidance, String text) {
        if (blank(guidance) || blank(text)) return null;
        return guidance.lines().map(String::strip)
            .filter(line -> line.startsWith("关键词：") || line.startsWith("关键词:"))
            .flatMap(line -> Arrays.stream(line.substring(4).split("[,，、]")))
            .map(String::strip).filter(term -> term.length() >= 2 && term.length() <= 24 && text.contains(term))
            .findFirst().orElse(null);
    }

    private static boolean compatibleRegion(String ticketRegion, String candidateRegion) {
        return blank(ticketRegion) || otherRegion(ticketRegion) || blank(candidateRegion) || sameRegion(ticketRegion, candidateRegion);
    }

    static boolean automaticRegionAllowed(String regionField, String region) {
        return blank(regionField) || !blank(region) && !otherRegion(region);
    }

    private static boolean otherRegion(String region) {
        return !blank(region) && ("other".equalsIgnoreCase(region.strip()) || "其他".equals(region.strip()));
    }

    private static boolean sameRegion(String left, String right) {
        return !blank(left) && !blank(right) && !otherRegion(left) && !otherRegion(right)
            && WaterDistrictCatalog.exactRoutingRegion(left).equals(WaterDistrictCatalog.exactRoutingRegion(right));
    }

    private SampleRanking analyzeSamples(List<Department> departments, Long templateId, String text, String category,
                                         String topic, String region, String topicField) {
        var search = text.isBlank() ? new TicketSampleIndexService.Search("缺少工单内容", List.of())
            : sampleIndex.find(templateId, text, category, topic, topicField);
        var recommendation = rankProduction(departments, topic, region, search, topic.isBlank(), text);
        if (recommendation.code() == null && !topic.isBlank() && !category.isBlank()
            && (!search.evidence().isEmpty() || search.message().startsWith("未命中"))) {
            var broader = sampleIndex.find(templateId, text, category, "", topicField);
            var fallback = rankProduction(departments, topic, region, broader, true, text);
            if (fallback.code() != null || completedState(null, fallback.reason()) == RoutingState.SEARCH_FAILED) {
                return new SampleRanking(fallback, broader, true);
            }
        }
        return new SampleRanking(recommendation, search, false);
    }

    private record SampleRanking(Recommendation recommendation, TicketSampleIndexService.Search search, boolean broader) { }

    static Recommendation rank(List<Department> departments, String topic, String region) {
        List<Candidate> candidates = ruleCandidates(departments, topic, region).stream().limit(5).toList();
        if (candidates.isEmpty()) return new Recommendation(null, candidates, "没有匹配的启用部门，待人工核验补齐");
        Candidate first = candidates.get(0);
        if (candidates.size() > 1 && candidates.get(1).score() == first.score()) {
            return new Recommendation(null, candidates, "同优先级部门不止一个，待人工核验补齐");
        }
        return new Recommendation(first.code(), candidates, first.reason());
    }

    private static List<Candidate> ruleCandidates(List<Department> departments, String topic, String region) {
        return departments.stream().filter(Department::available)
            .filter(department -> !topic.isBlank() && Arrays.stream(department.topics().split("\\R")).map(String::trim).anyMatch(topic::equals))
            .filter(department -> blank(department.region()) || sameRegion(region, department.region()))
            .map(department -> department.region().isBlank()
                ? new Candidate(department.code(), department.name(), 80, "匹配已配置的子主题")
                : new Candidate(department.code(), department.name(), 100, "匹配已配置的子主题及片区"))
            .sorted(Comparator.comparingInt(Candidate::score).reversed().thenComparing(Candidate::code)).toList();
    }

    /** Agent preview: same sample ranking as ticket routing, no manage permission required. */
    public PreviewResult preview(PreviewRequest request) {
        if (request == null || request.templateId() == null) {
            return PreviewResult.empty("请选择工单模板");
        }
        var template = templates.selectById(request.templateId());
        if (template == null || !tenant().equals(template.getTenantId()) || template.getBusinessType() != FormBusinessType.TICKET
            || !Boolean.TRUE.equals(template.getEnabled())) {
            return PreviewResult.empty("工单模板不可用");
        }
        Policy policy = policies().stream()
            .filter(item -> item.templateId().equals(request.templateId().toString()) && item.enabled())
            .findFirst()
            .orElse(null);
        if (policy == null) {
            return PreviewResult.empty("该模板未启用转派推荐");
        }
        String topic = clip(request.topic(), 64);
        String category = clip(request.category(), 64);
        String text = productionSearchText(clip(request.text(), 1500), null, null);
        if (topic.isBlank() || text.isBlank()) {
            return PreviewResult.empty("请填写业务主题和问题描述后再推荐");
        }
        if (policy.categoryValues() != null && !policy.categoryValues().isEmpty()
            && !category.isBlank() && !policy.categoryValues().contains(category)) {
            return PreviewResult.empty("当前工单类别不在推荐范围内");
        }
        String region = routingRegion(tenant(), request.templateId(), policy.regionField(), clip(request.region(), 128));
        var departmentRows = departments();
        var analysis = analyzeSamples(departmentRows, request.templateId(), text, category, topic, region, policy.topicField());
        Recommendation recommendation = analysis.recommendation();
        if (recommendation.code() == null) {
            return new PreviewResult(null, null, null, recommendation.reason(), recommendation.candidates());
        }
        Department hit = departmentRows.stream()
            .filter(item -> recommendation.code().equals(item.code()) && item.available())
            .findFirst()
            .orElse(null);
        if (hit == null) {
            return PreviewResult.empty("推荐部门已停用，请手动选择");
        }
        Double similarity = recommendation.candidates().isEmpty() ? null : recommendation.candidates().get(0).sampleSimilarity();
        String reason = recommendation.reason();
        if (similarity != null) {
            reason = reason + "（相似度 " + Math.round(similarity * 100) + "%）";
        }
        return new PreviewResult(hit.code(), hit.systemDeptId(), hit.name(), reason, recommendation.candidates());
    }

    public TrialResult trial(TrialRequest request) {
        if (request.templateId() == null) throw new ServiceException("请选择工单模板");
        var template = templates.selectById(request.templateId());
        if (template == null || !tenant().equals(template.getTenantId()) || template.getBusinessType() != FormBusinessType.TICKET
            || !Boolean.TRUE.equals(template.getEnabled())) throw new ServiceException("请选择已启用的工单模板");
        String topic = bounded(request.topic(), 64);
        String category = bounded(request.category(), 64);
        String regionInput = bounded(request.region(), 128);
        String text = productionSearchText(bounded(request.text(), 1500), null, null);
        if (topic.isBlank() || text.isBlank()) throw new ServiceException("请选择子主题并填写脱敏工单内容");
        if (!request.dataReviewed()) throw new ServiceException("请先确认试算内容已脱敏");
        Policy policy = policies().stream().filter(item -> item.templateId().equals(request.templateId().toString())).findFirst()
            .orElseThrow(() -> new ServiceException("请先保存该模板的推荐范围"));
        String region = routingRegion(tenant(), request.templateId(), policy.regionField(), regionInput);
        if (policy.categoryValues() != null && !policy.categoryValues().isEmpty() && !policy.categoryValues().contains(category)) {
            throw new ServiceException("请选择该模板允许推荐部门的工单类别");
        }
        var departmentRows = departments();
        var baseline = rank(departmentRows, topic, region);
        var analysis = analyzeSamples(departmentRows, request.templateId(), text, category, topic, region, policy.topicField());
        var search = analysis.search();
        var matches = search.evidence().stream()
            .filter(row -> compatibleRegion(region, row.region()))
            .sorted(Comparator.comparingDouble(TicketSampleIndexService.Evidence::similarity).reversed()).toList();
        return new TrialResult(baseline, analysis.recommendation(),
            search.message(), matches.stream().limit(5).toList());
    }

    private static String field(Map<String, Object> data, String key) {
        return data != null && data.get(key) instanceof CharSequence value ? value.toString().trim() : "";
    }

    private static String tenant() {
        String tenant = TenantHelper.getTenantId();
        if (tenant == null || tenant.isBlank()) throw new ServiceException("缺少租户上下文");
        return tenant;
    }

    private static String identifier(String raw, String label) {
        String value = bounded(raw, 64);
        if (!value.matches("[A-Za-z0-9_-]+")) throw new ServiceException(label + "格式不正确");
        return value;
    }

    private static String optionalIdentifier(String raw, String label) {
        String value = bounded(raw, 64);
        if (value.isEmpty()) return "";
        return identifier(value, label);
    }

    private static String clip(String raw, int max) {
        String value = raw == null ? "" : raw.trim();
        return value.length() > max ? value.substring(0, max) : value;
    }

    private static String bounded(String raw, int max) {
        String value = raw == null ? "" : raw.trim();
        if (value.length() > max) throw new ServiceException("配置内容超出允许长度");
        return value;
    }

    public record Department(String code, String name, boolean enabled, String topics, String region, String guidance,
                             String systemDeptId, boolean systemDeptActive, String externalDepartmentCode) {
        public Department(String code, String name, boolean enabled, String topics, String region, String guidance,
                          String systemDeptId, boolean systemDeptActive) {
            this(code, name, enabled, topics, region, guidance, systemDeptId, systemDeptActive, null);
        }
        boolean available() { return enabled && systemDeptId != null && systemDeptActive; }
    }
    public record SystemDepartment(String id, String parentId, String name) { }
    private record DepartmentBinding(Long id, String name) { }
    public record Policy(String templateId, boolean enabled, String topicField, String regionField,
                         String categoryField, List<String> categoryValues,
                         String reasonField, String accountField, String phoneField, Boolean autoDispatchEnabled) {
        public Policy(String templateId, boolean enabled, String topicField, String regionField,
                      String categoryField, List<String> categoryValues) {
            this(templateId, enabled, topicField, regionField, categoryField, categoryValues, "", "", "", false);
        }
    }
    public record Candidate(String code, String name, int score, String reason, Double sampleSimilarity, String sampleSourceKey,
                            Integer sampleVersion) {
        public Candidate(String code, String name, int score, String reason) {
            this(code, name, score, reason, null, null, null);
        }
    }
    record SampleText(String text, int version, String departmentId) { }
    public record SamplePreview(String content, boolean currentVersionOnly) { }
    public record DepartmentChoice(String code, String name) { }
    public record Recommendation(String code, List<Candidate> candidates, String reason) { }
    public enum RoutingState {
        RECOMMENDED, PENDING, MANUAL_REQUIRED, NOT_ELIGIBLE, NO_MATCH, SEARCH_FAILED, INDEX_NOT_READY, NO_CONTENT
    }
    public record TrialRequest(Long templateId, String category, String topic, String region, String text, boolean dataReviewed) { }
    public record TrialResult(Recommendation rules, Recommendation combined, String searchStatus, List<TicketSampleIndexService.Evidence> samples) { }
    public record PreviewRequest(Long templateId, String category, String topic, String region, String text) { }
    public record PreviewResult(String recommendedCode, String systemDeptId, String deptName, String reason, List<Candidate> candidates) {
        static PreviewResult empty(String reason) {
            return new PreviewResult(null, null, null, reason, List.of());
        }
    }
    private record Pending(String tenant, Long ticketId, String topicField, String regionField, Long templateId,
                           String categoryField, String callReason, String callerNumber, String accountNo) { }

    @lombok.Data
    @lombok.AllArgsConstructor
    public static class ResultView {
        private String recommendedCode;
        private List<Candidate> candidates;
        private String reason;
        private final String confirmedCode;
        private final String confirmedName;
        private boolean canConfirm;
        private boolean canRefresh;
        private boolean canTestSample;
        private String autoDispatchState;
        private RoutingState state;
        private List<DepartmentChoice> departments;
        private Map<String, SamplePreview> samplePreviews;
        private SearchInputs searchInputs;

        public ResultView(String recommendedCode, List<Candidate> candidates, String reason, String confirmedCode, String confirmedName) {
            this(recommendedCode, candidates, reason, confirmedCode, confirmedName, false, false, false, null, null, List.of(), Map.of(), null);
        }
    }
}
