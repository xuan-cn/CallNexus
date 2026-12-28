package org.dromara.customer.water.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.ai.domain.AiCallTranscriptSegment;
import org.dromara.ai.domain.AiRealtimeCallSession;
import org.dromara.ai.domain.AiTicketDraft;
import org.dromara.ai.mapper.AiCallTranscriptSegmentMapper;
import org.dromara.ai.mapper.AiRealtimeCallSessionMapper;
import org.dromara.ai.mapper.AiTicketDraftMapper;
import org.dromara.call.domain.CallSession;
import org.dromara.call.mapper.CallSessionMapper;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.OssService;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.customer.ticket.domain.Ticket;
import org.dromara.customer.ticket.domain.TicketProcessEvent;
import org.dromara.customer.ticket.domain.TicketStatus;
import org.dromara.customer.ticket.event.TicketAiVisitArmRequested;
import org.dromara.customer.ticket.event.TicketSampleRequested;
import org.dromara.customer.water.domain.WaterDispatchStatuses;
import org.dromara.customer.ticket.mapper.TicketMapper;
import org.dromara.customer.ticket.service.TicketClaimService;
import org.dromara.customer.ticket.mapper.TicketProcessEventMapper;
import org.dromara.customer.ticket.service.TicketRoutingService;
import org.dromara.customer.water.domain.dto.WaterVisitPolicyDtos;
import org.dromara.customer.water.client.WaterHttpClient;
import org.dromara.customer.water.client.WaterMockClient;
import org.dromara.customer.water.domain.WaterIntegrationConfig;
import org.dromara.customer.water.domain.WaterQueryLog;
import org.dromara.customer.water.domain.WaterTicketDispatch;
import org.dromara.customer.water.domain.dto.WaterDtos;
import org.dromara.customer.water.mapper.WaterIntegrationConfigMapper;
import org.dromara.customer.water.mapper.WaterQueryLogMapper;
import org.dromara.customer.water.mapper.WaterTicketDispatchMapper;
import org.dromara.customer.water.support.WaterDefaults;
import org.dromara.customer.water.support.WaterVisitSupport;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.redisson.api.RedissonClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
@Slf4j
public class WaterIntegrationService {
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter HOTLINE_TS = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final String SECRET_MASK = "********";

    private final WaterIntegrationConfigMapper configMapper;
    private final WaterTicketDispatchMapper dispatchMapper;
    private final org.dromara.customer.water.mapper.WaterTicketSecondaryOpMapper secondaryOpMapper;
    private final WaterQueryLogMapper queryLogMapper;
    private final TicketMapper ticketMapper;
    private final TicketClaimService ticketClaimService;
    private final TicketProcessEventMapper ticketProcessEventMapper;
    private final CallSessionMapper callSessionMapper;
    private final AiTicketDraftMapper aiTicketDraftMapper;
    private final AiRealtimeCallSessionMapper aiRealtimeCallSessionMapper;
    private final AiCallTranscriptSegmentMapper aiCallTranscriptSegmentMapper;
    private final OssService ossService;
    private final WaterMockClient mockClient;
    private final WaterHttpClient httpClient;
    private final WaterVisitPolicyService waterVisitPolicyService;
    private final WaterOutageService waterOutageService;
    private final WaterVisitLexicon waterVisitLexicon;
    private final JdbcTemplate jdbc;
    private final RedissonClient redis;
    private final ApplicationEventPublisher eventPublisher;
    @Value("${callnexus.ticket.auto.dispatch.enabled:false}")
    private boolean autoDispatchEnabled;

    public WaterDtos.ConfigView getConfig() {
        return toView(requireConfig());
    }

    @Transactional(rollbackFor = Exception.class)
    public WaterDtos.ConfigView saveConfig(WaterDtos.ConfigSaveRequest request) {
        WaterIntegrationConfig config = requireConfig();
        if (!"MOCK".equalsIgnoreCase(request.getMode()) && !"REAL".equalsIgnoreCase(request.getMode())) {
            throw new ServiceException("mode 仅支持 MOCK 或 REAL");
        }
        config.setMode(request.getMode().toUpperCase());
        config.setBaseUrl(request.getBaseUrl() == null ? "" : request.getBaseUrl().trim());
        config.setTimeoutMs(request.getTimeoutMs() == null ? 8000 : request.getTimeoutMs());
        config.setAuthType(request.getAuthType() == null ? "BEARER" : request.getAuthType().toUpperCase());
        if (StringUtils.hasText(request.getAuthSecret()) && !SECRET_MASK.equals(request.getAuthSecret())) {
            config.setAuthSecret(request.getAuthSecret().trim());
        }
        if (StringUtils.hasText(request.getCallbackSecret()) && !SECRET_MASK.equals(request.getCallbackSecret())) {
            config.setCallbackSecret(request.getCallbackSecret().trim());
        }
        List<WaterDtos.EndpointConfig> endpoints = request.getEndpoints() == null || request.getEndpoints().isEmpty()
            ? WaterDefaults.endpoints()
            : mergeEndpoints(request.getEndpoints());
        config.setEndpointsJson(JsonUtils.toJsonString(endpoints));
        List<WaterDtos.PlatformConfig> platforms = request.getPlatforms() == null || request.getPlatforms().isEmpty()
            ? WaterDefaults.platforms()
            : mergePlatforms(request.getPlatforms(), config.getPlatformsJson());
        config.setPlatformsJson(JsonUtils.toJsonString(platforms));
        List<WaterDtos.ForceHumanRule> rules = request.getForceHumanRules() == null || request.getForceHumanRules().isEmpty()
            ? WaterDefaults.forceHumanRules()
            : sanitizeForceHumanRules(request.getForceHumanRules());
        config.setForceHumanRulesJson(JsonUtils.toJsonString(rules));
        configMapper.updateById(config);
        httpClient.clearTokenCache();
        return toView(config);
    }

    @Transactional(rollbackFor = Exception.class)
    public WaterDtos.ConfigView resetConfig() {
        WaterIntegrationConfig config = requireConfig();
        config.setMode("REAL");
        config.setBaseUrl("https://water-customer.example.com/api");
        config.setTimeoutMs(8000);
        config.setAuthType("BEARER");
        config.setAuthSecret(null);
        config.setCallbackSecret(null);
        config.setEndpointsJson(JsonUtils.toJsonString(WaterDefaults.endpoints()));
        config.setPlatformsJson(JsonUtils.toJsonString(WaterDefaults.platforms()));
        config.setForceHumanRulesJson(JsonUtils.toJsonString(WaterDefaults.forceHumanRules()));
        configMapper.updateById(config);
        httpClient.clearTokenCache();
        return toView(config);
    }

    /** 坐席弹屏：转人工交接上下文（AI小结/来源/强制人工识别） */
    public WaterDtos.CallHandoffContext resolveHandoff(String businessCallId, String phoneHint) {
        WaterDtos.CallHandoffContext ctx = new WaterDtos.CallHandoffContext();
        ctx.setBusinessCallId(businessCallId);
        ctx.setCallSource("USER");
        ctx.setCallSourceLabel("用户来电");
        ctx.setForceHuman(false);

        CallSession call = null;
        if (StringUtils.hasText(businessCallId)) {
            call = callSessionMapper.selectOne(new LambdaQueryWrapper<CallSession>()
                .eq(CallSession::getBusinessCallId, businessCallId)
                .orderByDesc(CallSession::getId)
                .last("LIMIT 1"));
        }
        String caller = call != null ? call.getCallerNumber() : null;
        String called = call != null ? call.getCalledNumber() : null;
        if (!StringUtils.hasText(caller)) {
            caller = phoneHint;
        }
        ctx.setCallerNumber(caller);
        ctx.setCalledNumber(called);

        WaterDtos.ForceHumanRule matched = matchForceHumanRule(caller, called);
        if (matched != null) {
            ctx.setForceHuman(true);
            ctx.setCallSource(matched.getCallSource());
            ctx.setCallSourceLabel(StringUtils.hasText(matched.getLabel()) ? matched.getLabel() : callSourceLabel(matched.getCallSource()));
            ctx.setForceHumanHint(matched.getHint());
        }

        AiRealtimeCallSession aiSession = null;
        if (StringUtils.hasText(businessCallId)) {
            aiSession = aiRealtimeCallSessionMapper.selectOne(new LambdaQueryWrapper<AiRealtimeCallSession>()
                .eq(AiRealtimeCallSession::getBusinessCallId, businessCallId)
                .orderByDesc(AiRealtimeCallSession::getId)
                .last("LIMIT 1"));
        }
        if (aiSession != null) {
            ctx.setFromAiTransfer(true);
            String reason = transferReasonText(aiSession.getFailureReason());
            if (StringUtils.hasText(reason)) {
                ctx.setTransferReason(reason);
            } else if (Boolean.TRUE.equals(ctx.getForceHuman())) {
                ctx.setTransferReason("强制转人工来源，智能客服不展开问答");
            } else {
                ctx.setTransferReason("智能客服已转人工");
            }
        } else if (Boolean.TRUE.equals(ctx.getForceHuman())) {
            ctx.setFromAiTransfer(false);
            ctx.setTransferReason(StringUtils.hasText(ctx.getForceHumanHint())
                ? ctx.getForceHumanHint()
                : "该来源应直达人工坐席");
        }

        AiTicketDraft draft = null;
        if (StringUtils.hasText(businessCallId)) {
            draft = aiTicketDraftMapper.selectOne(new LambdaQueryWrapper<AiTicketDraft>()
                .eq(AiTicketDraft::getSourceCallId, businessCallId)
                .orderByDesc(AiTicketDraft::getId)
                .last("LIMIT 1"));
        }
        if (draft != null) {
            ctx.setDraftId(draft.getId());
            ctx.setDraftTitle(draft.getTitle());
            if (StringUtils.hasText(draft.getSummary())) {
                ctx.setSummary(draft.getSummary());
            }
            Map<String, Object> form = parseDraftForm(draft.getFormDataJson());
            TicketMapper.TicketBusinessFields mapping = draft.getTicketTemplateId() == null ? null
                : ticketMapper.selectTicketBusinessFields(TenantHelper.getTenantId(), draft.getTicketTemplateId());
            ctx.setSuggestedBizCategory(textOfMapped(form, mapping == null ? null : mapping.categoryField(),
                "bizCategory", "level1"));
            ctx.setSuggestedBizTopic(textOfMapped(form, mapping == null ? null : mapping.topicField(),
                "bizTopic", "level2"));
            // 转办部门：优先草稿表独立字段（与正式工单 assign_dept 分离），再回退 formDataJson
            String draftDeptCode = StringUtils.hasText(draft.getSuggestedDeptCode())
                ? draft.getSuggestedDeptCode()
                : textOf(form, "suggestedDeptCode", "assignDeptCode");
            String draftDeptName = StringUtils.hasText(draft.getSuggestedDeptName())
                ? draft.getSuggestedDeptName()
                : textOf(form, "suggestedDeptName", "assignDeptName");
            ctx.setSuggestedDeptCode(draftDeptCode);
            ctx.setSuggestedDeptName(draftDeptName);
            ctx.setSuggestedUrgency(textOf(form, "urgency", "urgencyName"));
            ctx.setSourceRefNo(textOf(form, "sourceRefNo"));
            ctx.setAccountNo(textOfMapped(form, mapping == null ? null : mapping.accountField(), "accountNo"));
            String formSource = textOf(form, "callSource", "sourceChannel");
            if (StringUtils.hasText(formSource) && !Boolean.TRUE.equals(ctx.getForceHuman())) {
                ctx.setCallSource(formSource);
                ctx.setCallSourceLabel(callSourceLabel(formSource));
            }
        }

        if (StringUtils.hasText(businessCallId)) {
            List<AiCallTranscriptSegment> segments = aiCallTranscriptSegmentMapper.selectList(
                new LambdaQueryWrapper<AiCallTranscriptSegment>()
                    .eq(AiCallTranscriptSegment::getBusinessCallId, businessCallId)
                    .last("ORDER BY IFNULL(message_time, create_time) ASC, id ASC LIMIT 40"));
            ctx.setConversationTurns(segments.size());
            ctx.setHasAiConversation(!segments.isEmpty());
            if (!StringUtils.hasText(ctx.getSummary()) && !segments.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                int used = 0;
                for (int i = Math.max(0, segments.size() - 8); i < segments.size(); i++) {
                    AiCallTranscriptSegment seg = segments.get(i);
                    if (!StringUtils.hasText(seg.getTextContent())) {
                        continue;
                    }
                    String speaker = switch (String.valueOf(seg.getSpeaker() == null ? "" : seg.getSpeaker()).toUpperCase()) {
                        case "CUSTOMER" -> "客户";
                        case "AGENT" -> "坐席";
                        case "AI" -> "智能体";
                        case "SYSTEM" -> "系统";
                        default -> "通话方";
                    };
                    if (sb.length() > 0) {
                        sb.append(' ');
                    }
                    sb.append(speaker).append('：').append(seg.getTextContent().trim());
                    used++;
                    if (used >= 6 || sb.length() > 360) {
                        break;
                    }
                }
                if (sb.length() > 0) {
                    ctx.setSummary(sb.toString());
                }
            }
        }
        if (!StringUtils.hasText(ctx.getCallSourceLabel())) {
            ctx.setCallSourceLabel(callSourceLabel(ctx.getCallSource()));
        }
        return ctx;
    }

    public WaterDtos.AccountByPhoneResult accountByPhone(String phone, WaterDtos.QueryContext ctx) {
        long start = System.currentTimeMillis();
        WaterIntegrationConfig config = requireConfig();
        ensureEnabled(config, "accountByPhone");
        WaterDtos.AccountByPhoneResult result = softQuery(
            config, "accountByPhone",
            () -> mockClient.accountByPhone(phone),
            () -> httpClient.accountByPhone(config, phone));
        writeQueryLog("accountByPhone", phone, result.getAccountNo(),
            ctx, result.getAccountNo() != null ? "HIT" : "MISS",
            result.getAccountNo() != null, (int) (System.currentTimeMillis() - start), result);
        return result;
    }

    public WaterDtos.AccountProfile accountProfile(String accountNo, WaterDtos.QueryContext ctx) {
        long start = System.currentTimeMillis();
        WaterIntegrationConfig config = requireConfig();
        ensureEnabled(config, "accountProfile");
        WaterDtos.AccountProfile result = softQuery(
            config, "accountProfile",
            () -> mockClient.accountProfile(accountNo),
            () -> httpClient.accountProfile(config, accountNo));
        writeQueryLog("accountProfile", ctx == null ? null : ctx.getPhone(), accountNo,
            ctx, "OK", true, (int) (System.currentTimeMillis() - start), result);
        return result;
    }

    public WaterDtos.BillingResult billing(String accountNo, String channel, WaterDtos.QueryContext ctx) {
        long start = System.currentTimeMillis();
        WaterIntegrationConfig config = requireConfig();
        ensureEnabled(config, "billing");
        WaterDtos.BillingResult result;
        try {
            if (isMock(config)) {
                result = mockClient.billing(accountNo);
            } else {
                if (!httpClient.isRemoteReady(config, "billing")) {
                    throw new ServiceException("营收余额接口未接通");
                }
                result = httpClient.billing(config, accountNo, channel);
            }
        } catch (RuntimeException ex) {
            writeQueryLog("billing", ctx == null ? null : ctx.getPhone(), accountNo,
                ctx, "FAIL", false, (int) (System.currentTimeMillis() - start),
                Map.of("error", Objects.toString(ex.getMessage(), ex.getClass().getSimpleName())));
            throw ex;
        }
        writeQueryLog("billing", ctx == null ? null : ctx.getPhone(), accountNo,
            ctx, result.getResponseCode(), "成功".equals(result.getResponseCode()),
            (int) (System.currentTimeMillis() - start), Map.of(
                "responseCode", Objects.toString(result.getResponseCode(), ""),
                "balance", Objects.toString(result.getBalance(), "")
            ));
        return result;
    }

    /** 缴费记录 · 营收 /pay */
    public WaterDtos.PayResult pay(String accountNo, WaterDtos.QueryContext ctx) {
        long start = System.currentTimeMillis();
        WaterIntegrationConfig config = requireConfig();
        ensureEnabled(config, "pay");
        WaterDtos.PayResult result = softQuery(
            config, "pay",
            () -> mockClient.pay(accountNo),
            () -> httpClient.pay(config, accountNo));
        writeQueryLog("pay", ctx == null ? null : ctx.getPhone(), accountNo,
            ctx, result.getResponseCode(), "成功".equals(result.getResponseCode()),
            (int) (System.currentTimeMillis() - start),
            Map.of("count", result.getItems() == null ? 0 : result.getItems().size()));
        return result;
    }

    /** 用水信息 · 营收 /waterBill */
    public WaterDtos.WaterUsageResult waterBill(String accountNo, WaterDtos.QueryContext ctx) {
        long start = System.currentTimeMillis();
        WaterIntegrationConfig config = requireConfig();
        ensureEnabled(config, "waterBill");
        WaterDtos.WaterUsageResult result = softQuery(
            config, "waterBill",
            () -> mockClient.waterBill(accountNo),
            () -> httpClient.waterBill(config, accountNo));
        writeQueryLog("waterBill", ctx == null ? null : ctx.getPhone(), accountNo,
            ctx, result.getResponseCode(), "成功".equals(result.getResponseCode()),
            (int) (System.currentTimeMillis() - start),
            Map.of("count", result.getItems() == null ? 0 : result.getItems().size()));
        return result;
    }

    public WaterDtos.OutageResult outage(String accountNo, WaterDtos.QueryContext ctx) {
        long start = System.currentTimeMillis();
        WaterDtos.OutageResult local = waterOutageService.findActiveForAccount(accountNo);
        if (local != null && Boolean.TRUE.equals(local.getHasOutage())) {
            writeQueryLog("outage", ctx == null ? null : ctx.getPhone(), accountNo,
                ctx, "HAS_OUTAGE_LOCAL", true, (int) (System.currentTimeMillis() - start),
                Map.of("hasOutage", true, "source", "local"));
            return local;
        }
        WaterDtos.OutageResult upcoming = waterOutageService.findUpcomingForAccount(accountNo);
        if (upcoming != null && Boolean.TRUE.equals(upcoming.getUpcoming())) {
            writeQueryLog("outage", ctx == null ? null : ctx.getPhone(), accountNo,
                ctx, "UPCOMING_LOCAL", true, (int) (System.currentTimeMillis() - start),
                Map.of("hasOutage", false, "upcoming", true, "source", "local"));
            return upcoming;
        }
        WaterDtos.OutageResult restored = waterOutageService.findRestoredForAccount(accountNo);
        if (restored != null && Boolean.TRUE.equals(restored.getRestored())) {
            writeQueryLog("outage", ctx == null ? null : ctx.getPhone(), accountNo,
                ctx, "RESTORED_LOCAL", true, (int) (System.currentTimeMillis() - start),
                Map.of("hasOutage", false, "restored", true, "source", "local"));
            return restored;
        }
        WaterIntegrationConfig config = requireConfig();
        ensureEnabled(config, "outage");
        WaterDtos.OutageResult result = softQuery(
            config, "outage",
            () -> mockClient.outage(accountNo),
            () -> httpClient.outage(config, accountNo));
        writeQueryLog("outage", ctx == null ? null : ctx.getPhone(), accountNo,
            ctx, Boolean.TRUE.equals(result.getHasOutage()) ? "HAS_OUTAGE" : "NO_OUTAGE",
            true, (int) (System.currentTimeMillis() - start),
            Map.of("hasOutage", result.getHasOutage()));
        return result;
    }

    public List<WaterDtos.DepartmentNode> departments() {
        WaterIntegrationConfig config = requireConfig();
        ensureEnabled(config, "departments");
        return softQuery(
            config, "departments",
            mockClient::departments,
            () -> httpClient.departments(config));
    }

    /** 平台传业务参数，客户回推荐转办部门 */
    public WaterDtos.DepartmentSuggestResult suggestDepartment(WaterDtos.DepartmentSuggestRequest request) {
        WaterIntegrationConfig config = requireConfig();
        ensureEnabled(config, "departmentSuggest");
        WaterDtos.DepartmentSuggestRequest payload = request == null ? new WaterDtos.DepartmentSuggestRequest() : request;
        return softQuery(
            config, "departmentSuggest",
            () -> mockClient.suggestDepartment(payload),
            () -> httpClient.suggestDepartment(config, payload));
    }

    @Transactional(rollbackFor = Exception.class)
    /**
     * 二次操作同步客户二级系统：催办/重发/终止/跟进。
     * 本地子表由工单过程服务写入后调用本方法。
     */
    public WaterDtos.TicketSecondaryOpResult pushSecondaryOp(WaterDtos.TicketSecondaryOpRequest request) {
        if (request == null || !StringUtils.hasText(request.getOpType()) || !StringUtils.hasText(request.getTicketNo())) {
            throw new ServiceException("二次操作缺少 opType 或 ticketNo");
        }
        String op = request.getOpType().trim().toUpperCase();
        if ("URGE".equals(op) || "RESEND".equals(op) || "FOLLOW".equals(op)) {
            throw new ServiceException("管网二级仅提供创建、查询、终止接口，不支持" + op);
        }
        String apiKey = switch (op) {
            case "TERMINATE" -> "ticketTerminate";
            default -> throw new ServiceException("不支持的二次操作: " + op);
        };
        WaterIntegrationConfig config = requireConfig();
        ensureEnabled(config, apiKey);
        request.setOpType(op);
        if (!StringUtils.hasText(request.getOperatedAt())) {
            request.setOperatedAt(LocalDateTime.now().format(TS));
        }
        if (isMock(config) || !httpClient.isRemoteReady(config, apiKey)) {
            WaterDtos.TicketSecondaryOpResult local = new WaterDtos.TicketSecondaryOpResult();
            local.setAccepted(true);
            local.setMessage("二级终止接口未接通，已本地终止");
            return local;
        }
        return httpClient.ticketSecondaryOp(config, apiKey, request);
    }

    public WaterDtos.TicketPushResult pushTicket(WaterDtos.TicketPushRequest request) {
        var lock = redis.getLock(dispatchLockKey(TenantHelper.getTenantId(), request.getTicketNo()));
        if (!lock.tryLock()) throw new ServiceException("工单正在推送，请稍后核对结果");
        try {
            return pushTicketLocked(request);
        } finally {
            lock.unlock();
        }
    }

    private WaterDtos.TicketPushResult pushTicketLocked(WaterDtos.TicketPushRequest request) {
        WaterIntegrationConfig config = requireConfig();
        ensureEnabled(config, "ticketPush");
        Ticket ticket = findTicketByNo(request.getTicketNo());
        if (ticket != null) {
            ticketClaimService.assertWritable(ticket);
            if (org.dromara.customer.ticket.support.TicketHandlePaths.isInternal(ticket.getHandlePath())) {
                throw new ServiceException("内部工单不可推送二级，请在内部工单菜单按节点办理");
            }
        }
        boolean useTicketDepartment = !StringUtils.hasText(request.getSuggestedDeptCode());
        if (ticket != null && !jdbc.queryForList("""
            SELECT ticket_id FROM cc_ticket_routing_result WHERE tenant_id = ? AND ticket_id = ?
                AND auto_dispatch_state IN ('SENDING', 'VERIFY_REQUIRED', 'SENT')
            """, Long.class, ticket.getTenantId(), ticket.getId()).isEmpty()) {
            throw new ServiceException("已有自动派单记录，请核对第三方状态，不要重复推送");
        }
        if (useTicketDepartment) {
            if (ticket == null || ticketMapper.selectDataScopeById(ticket.getId()) == null) {
                throw new ServiceException("工单不存在或无权操作");
            }
            if (!"formal".equalsIgnoreCase(ticket.getTicketKind()) || ticket.getTicketStatus() != TicketStatus.OPEN
                || StringUtils.hasText(ticket.getExternalTicketNo())) {
                throw new ServiceException("只有尚未推送的待处理正式工单可以推送");
            }
        }
        if (ticket != null) {
            fillPushRequestFromTicket(request, ticket);
        }
        var routing = ticket != null && useTicketDepartment
            ? ticketMapper.selectDispatchDepartment(ticket.getTenantId(), ticket.getId()) : null;
        fillPushDepartment(request, ticket, routing);
        if (!StringUtils.hasText(request.getPushedAt())) {
            request.setPushedAt(LocalDateTime.now().format(TS));
        }
        boolean mock = isMock(config);
        WaterDtos.TicketPushResult result = mock
            ? mockClient.ticketPush(request)
            : httpClient.ticketPush(config, request);
        if (Boolean.TRUE.equals(result.getAccepted()) && StringUtils.hasText(result.getExternalTicketNo())) {
            upsertDispatchAfterPush(ticket, request, result);
        }
        return result;
    }

    private static String dispatchLockKey(String tenant, String ticketNo) {
        return "cnx:water:push:" + tenant + ":" + ticketNo;
    }

    @EventListener
    public void autoDispatch(TicketRoutingService.AutoDispatchRequested event) {
        if (!autoDispatchEnabled || !event.tenant().equals(TenantHelper.getTenantId())) return;
        var config = configMapper.selectOne(new LambdaQueryWrapper<WaterIntegrationConfig>().last("LIMIT 1"));
        if (!autoPushConfigured(config)) return;
        Ticket ticket = ticketMapper.selectById(event.ticketId());
        if (ticket == null || !event.tenant().equals(ticket.getTenantId()) || !StringUtils.hasText(ticket.getCallReason())) return;
        var lock = redis.getLock(dispatchLockKey(event.tenant(), ticket.getTicketNo()));
        if (!lock.tryLock()) return;
        try {
            var departments = jdbc.query("""
                SELECT r.external_department_code, d.dept_name FROM cc_ticket_routing_department r
                JOIN sys_dept d ON d.tenant_id = r.tenant_id AND d.dept_id = r.system_dept_id
                WHERE r.tenant_id = ? AND r.department_code = ? AND r.enabled = 1 AND d.status = '0' AND d.del_flag = '0'
                """, (rs, row) -> new String[]{rs.getString(1), rs.getString(2)}, event.tenant(), event.departmentCode());
            if (departments.size() != 1 || !StringUtils.hasText(departments.get(0)[0])) return;
            String[] department = departments.get(0);
            String externalCode = department[0].strip();
            if (externalCode.startsWith("SYS_DEPT_")) return;
            int claimed = jdbc.update("""
                UPDATE cc_ticket_routing_result r
                JOIN cc_ticket t ON t.tenant_id = r.tenant_id AND t.id = r.ticket_id
                JOIN cc_ticket_routing_policy p ON p.tenant_id = t.tenant_id AND p.template_id = t.template_id
                SET r.auto_dispatch_state = 'SENDING', r.auto_dispatch_department = ?, r.auto_dispatch_time = CURRENT_TIMESTAMP(3)
                WHERE r.tenant_id = ? AND r.ticket_id = ? AND r.recommended_code = ?
                  AND r.candidates_json = CAST(? AS JSON)
                  AND r.auto_dispatch_state IS NULL AND r.confirmed_code IS NULL
                  AND t.deleted = 0 AND t.ticket_status = 'OPEN' AND t.ticket_kind = 'formal'
                  AND COALESCE(t.external_ticket_no, '') = '' AND COALESCE(t.assign_dept_code, '') = ''
                  AND p.enabled = 1 AND p.auto_dispatch_enabled = 1
                  AND t.create_time > p.auto_dispatch_since AND p.category_field <> ''
                  AND EXISTS (SELECT 1 FROM cc_form_submission s
                    WHERE s.tenant_id = t.tenant_id AND s.template_id = t.template_id AND s.business_id = t.id
                      AND s.business_type = 'TICKET' AND s.deleted = 0
                      AND JSON_CONTAINS(p.category_values_json, JSON_EXTRACT(s.form_data, CONCAT('$.', p.category_field))) = 1)
                """, externalCode, event.tenant(), event.ticketId(), event.departmentCode(), event.candidatesJson());
            if (claimed != 1) return;
            String state = "VERIFY_REQUIRED";
            try {
                var request = new WaterDtos.TicketPushRequest();
                request.setTicketNo(ticket.getTicketNo());
                request.setSuggestedDeptCode(externalCode);
                request.setSuggestedDeptName(department[1]);
                fillPushRequestFromTicket(request, ticket);
                request.setUrgency(first(request.getUrgency(), "普通"));
                request.setPushedAt(LocalDateTime.now().format(TS));
                var result = httpClient.ticketPush(config, request);
                if (Boolean.TRUE.equals(result.getAccepted()) && StringUtils.hasText(result.getExternalTicketNo())) {
                    upsertDispatchAfterPush(ticket, request, result);
                    state = "SENT";
                } else if (Boolean.FALSE.equals(result.getAccepted())) {
                    state = "REJECTED";
                }
            } catch (RuntimeException exception) {
                log.warn("自动派单异常: ticketId={}, state={}, type={}", event.ticketId(), state, exception.getClass().getSimpleName());
            } finally {
                jdbc.update("""
                    UPDATE cc_ticket_routing_result SET auto_dispatch_state = ?
                    WHERE tenant_id = ? AND ticket_id = ? AND auto_dispatch_state = 'SENDING'
                    """, state, event.tenant(), event.ticketId());
            }
        } finally {
            lock.unlock();
        }
    }

    private boolean autoPushConfigured(WaterIntegrationConfig config) {
        return config != null && "REAL".equalsIgnoreCase(config.getMode())
            && httpClient.endpointEnabled(config, "ticketPush")
            && httpClient.isRemoteReady(config, "ticketPush");
    }

    static void fillPushDepartment(WaterDtos.TicketPushRequest request, Ticket ticket, TicketMapper.DispatchDepartment routing) {
        if (!StringUtils.hasText(request.getSuggestedDeptCode())) {
            boolean confirmed = routing != null && StringUtils.hasText(routing.confirmedCode());
            if (!confirmed && ticket != null && StringUtils.hasText(ticket.getAssignDeptCode())) {
                request.setSuggestedDeptCode(ticket.getAssignDeptCode());
                request.setSuggestedDeptName(ticket.getAssignDeptName());
            } else if (routing != null) {
                if (!StringUtils.hasText(routing.externalCode())) {
                    throw new ServiceException("当前转派部门不可用或未配置第三方部门编码，请在转派配置中核对");
                }
                request.setSuggestedDeptCode(routing.externalCode());
                request.setSuggestedDeptName(routing.departmentName());
            }
        }
        if (!StringUtils.hasText(request.getSuggestedDeptCode())) throw new ServiceException("请填写第三方转办部门编码");
        if (request.getSuggestedDeptCode().strip().startsWith("SYS_DEPT_")) {
            throw new ServiceException("系统部门规则编码不能用于第三方推送，请配置第三方部门编码");
        }
    }

    /** 按平台工单号重新组装并推送二级（失败重试 / 未推送补推） */
    public WaterDtos.TicketPushResult repushTicket(String ticketNo) {
        Ticket ticket = findTicketByNo(ticketNo);
        if (ticket == null) {
            throw new ServiceException("工单不存在");
        }
        if (!WaterVisitSupport.isFormalTicket(ticket)) {
            throw new ServiceException("仅正式工单可推送二级");
        }
        WaterDtos.TicketPushRequest request = new WaterDtos.TicketPushRequest();
        request.setTicketNo(ticket.getTicketNo());
        request.setIssueDescription(StringUtils.hasText(ticket.getCallReason()) ? ticket.getCallReason() : "正式工单补推二级");
        request.setUrgency(StringUtils.hasText(ticket.getUrgencyName()) ? ticket.getUrgencyName() : "普通");
        return pushTicket(request);
    }

    private void fillPushRequestFromTicket(WaterDtos.TicketPushRequest request, Ticket ticket) {
        request.setTicketId(ticket.getId());
        if (!StringUtils.hasText(request.getCallerNumber())) {
            request.setCallerNumber(ticket.getCallerNumber());
        }
        if (!StringUtils.hasText(request.getAccountNo())) {
            request.setAccountNo(ticket.getAccountNo());
        }
        if (!StringUtils.hasText(request.getBizCategory()) && StringUtils.hasText(ticket.getBizCategory())) {
            request.setBizCategory(ticket.getBizCategory());
        }
        if (!StringUtils.hasText(request.getBizTopic()) && StringUtils.hasText(ticket.getBizTopic())) {
            request.setBizTopic(ticket.getBizTopic());
        }
        if (!StringUtils.hasText(request.getDistrict()) && StringUtils.hasText(ticket.getDistrict())) {
            // 对方 QY=EventAreaTxt：保留工单片区，推送时再映射为东区/西区/多巴等下拉值
            request.setDistrict(ticket.getDistrict().trim());
        }
        if (!StringUtils.hasText(request.getCallSource()) && StringUtils.hasText(ticket.getCallSource())) {
            request.setCallSource(ticket.getCallSource());
        }
        if (!StringUtils.hasText(request.getCallSourceLabel()) && StringUtils.hasText(ticket.getCallSource())) {
            request.setCallSourceLabel(callSourceLabel(ticket.getCallSource()));
        }
        if (!StringUtils.hasText(request.getIssueDescription()) && StringUtils.hasText(ticket.getCallReason())) {
            request.setIssueDescription(ticket.getCallReason());
        }
        if (!StringUtils.hasText(request.getUrgency()) && StringUtils.hasText(ticket.getUrgencyName())) {
            request.setUrgency(ticket.getUrgencyName());
        }
        if (!StringUtils.hasText(request.getCallTime()) && ticket.getCreateTime() != null) {
            request.setCallTime(LocalDateTime.ofInstant(ticket.getCreateTime().toInstant(),
                ZoneId.systemDefault()).format(TS));
        }
        enrichPushFromForm(request, ticket);
        if (!StringUtils.hasText(request.getRecordingUrl())) {
            request.setRecordingUrl(resolveRecordingUrl(ticket.getSourceCallId()));
        }
    }

    /** 从表单补区域/联系人/地址；区域(EventAreaTxt→QY)优先补全 */
    private void enrichPushFromForm(WaterDtos.TicketPushRequest request, Ticket ticket) {
        if (ticket == null || ticket.getId() == null) {
            return;
        }
        try {
            List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT form_data FROM cc_form_submission
                WHERE tenant_id = ? AND business_type = 'TICKET' AND business_id = ? AND deleted = 0
                ORDER BY create_time DESC LIMIT 1
                """, ticket.getTenantId(), ticket.getId());
            if (rows.isEmpty() || rows.get(0).get("form_data") == null) {
                return;
            }
            Object parsed = JsonUtils.parseObject(String.valueOf(rows.get(0).get("form_data")), Object.class);
            if (!(parsed instanceof Map<?, ?> form)) {
                return;
            }
            // 区域最关键：EventAreaTxt / QY / district
            if (!StringUtils.hasText(request.getDistrict())) {
                Object district = firstForm(form, "EventAreaTxt", "eventAreaTxt", "QY", "district", "region", "area");
                if (district != null) {
                    request.setDistrict(String.valueOf(district).trim());
                }
            }
            if (!StringUtils.hasText(request.getContactName())) {
                Object name = firstForm(form, "CustomerName", "customerName", "contactName", "LXR", "callerName");
                if (name != null) {
                    request.setContactName(String.valueOf(name).trim());
                }
            }
            if (!StringUtils.hasText(request.getAddress())) {
                Object addr = firstForm(form, "CustomerAddress", "customerAddress", "address", "contactAddress", "DZ", "waterAddress");
                if (addr != null) {
                    request.setAddress(String.valueOf(addr).trim());
                }
            }
        } catch (Exception ex) {
            log.debug("推送补全表单字段失败 ticketId={}: {}", ticket.getId(), ex.getMessage());
        }
    }

    private static Object firstForm(Map<?, ?> form, String... keys) {
        if (form == null || keys == null) {
            return null;
        }
        for (String key : keys) {
            Object value = form.get(key);
            if (value != null && StringUtils.hasText(String.valueOf(value))) {
                return value;
            }
        }
        return null;
    }

    private String resolveRecordingUrl(String businessCallId) {
        if (!StringUtils.hasText(businessCallId)) {
            return null;
        }
        CallSession session = callSessionMapper.selectOne(new LambdaQueryWrapper<CallSession>()
            .eq(CallSession::getBusinessCallId, businessCallId.trim())
            .orderByDesc(CallSession::getId)
            .last("LIMIT 1"));
        if (session == null || session.getRecordingOssId() == null) {
            return null;
        }
        try {
            return ossService.selectUrlById(session.getRecordingOssId(), Duration.ofHours(24));
        } catch (Exception ignored) {
            return null;
        }
    }

    public WaterDtos.DispatchStatusView getDispatch(String ticketNo, String externalTicketNo) {
        WaterTicketDispatch entity = findDispatch(ticketNo, externalTicketNo);
        return entity == null ? null : toDispatchView(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public WaterDtos.DispatchStatusView queryStatus(String ticketNo, String externalTicketNo) {
        WaterIntegrationConfig config = requireConfig();
        ensureEnabled(config, "ticketStatus");
        WaterTicketDispatch local = findDispatch(ticketNo, externalTicketNo);
        String ext = externalTicketNo;
        if (!StringUtils.hasText(ext) && local != null) {
            ext = local.getExternalTicketNo();
        }
        // 从未推送：无本地 dispatch、无二级单号 → 不查远端/不 MOCK 造单，避免打开处理页就被写成「待签收」
        if (local == null && !StringUtils.hasText(ext)) {
            Ticket ticket = findTicketByNo(ticketNo);
            if (ticket != null && StringUtils.hasText(ticket.getExternalTicketNo())) {
                ext = ticket.getExternalTicketNo();
            } else {
                return null;
            }
        }
        if (isMock(config)) {
            WaterDtos.DispatchStatusView remote = local != null
                ? toDispatchView(local)
                : mockClient.ticketStatus(ticketNo, ext);
            return persistDispatchFromRemote(remote, false);
        }
        // 占位地址 / 未配 baseUrl：不打远端，静默回本地，避免处理页弹 customer api failed
        if (!httpClient.isRemoteReady(config, "ticketStatus")) {
            return local == null ? null : toDispatchView(local);
        }
        try {
            WaterDtos.DispatchStatusView remote = httpClient.ticketStatus(config, ticketNo, ext);
            return persistDispatchFromRemote(remote, false, true);
        } catch (Exception ex) {
            log.warn("二级工单状态查询失败，回退本地: ticketNo={}, err={}",
                ticketNo, ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
            return local == null ? null : toDispatchView(local);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public WaterDtos.DispatchStatusView applyCallback(String tenantId, String callbackSecret, WaterDtos.DispatchStatusView payload) {
        if (!StringUtils.hasText(tenantId)) {
            throw new ServiceException("缺少租户 X-Tenant-Id");
        }
        return TenantHelper.dynamic(tenantId, () -> {
            WaterIntegrationConfig config = requireConfig();
            ensureEnabled(config, "ticketCallback");
            String expected = config.getCallbackSecret();
            if (StringUtils.hasText(expected) && !Objects.equals(expected, callbackSecret)) {
                throw new ServiceException("回调验签失败");
            }
            if (payload == null || !StringUtils.hasText(payload.getExternalTicketNo()) && !StringUtils.hasText(payload.getTicketNo())) {
                throw new ServiceException("回调缺少工单号");
            }
            return persistDispatchFromRemote(payload, true, !isMock(config));
        });
    }

    /**
     * 热线 SynOrderState 兼容入口：字段不变，仅 URL 为我方回调地址。
     */
    @Transactional(rollbackFor = Exception.class)
    public WaterDtos.DispatchStatusView applyHotlineSynOrderState(String tenantId,
                                                                  String callbackSecret,
                                                                  WaterDtos.HotlineSynOrderStateRequest body) {
        if (body == null || !StringUtils.hasText(body.getResponseID())) {
            throw new ServiceException("缺少 responseID（工单编号）");
        }
        if (!StringUtils.hasText(body.getResponseState())) {
            throw new ServiceException("缺少 responseState（工单状态）");
        }
        if (!StringUtils.hasText(tenantId)) {
            throw new ServiceException("缺少租户 tenantId");
        }
        return TenantHelper.dynamic(tenantId, () -> {
            WaterIntegrationConfig config = requireConfig();
            ensureEnabled(config, "ticketCallback");
            String expected = config.getCallbackSecret();
            if (StringUtils.hasText(expected) && !Objects.equals(expected, callbackSecret)) {
                throw new ServiceException("回调验签失败");
            }
            return persistDispatchFromRemote(mapHotlineSynOrderState(body), true, !isMock(config));
        });
    }

    /** 热线 SynOrderState 字段 → 内部派单状态视图 */
    private WaterDtos.DispatchStatusView mapHotlineSynOrderState(WaterDtos.HotlineSynOrderStateRequest body) {
        WaterDtos.DispatchStatusView payload = new WaterDtos.DispatchStatusView();
        String id = body.getResponseID().trim();
        Ticket byTicketNo = findTicketByNo(id);
        if (byTicketNo != null) {
            payload.setTicketNo(byTicketNo.getTicketNo());
            if (StringUtils.hasText(byTicketNo.getExternalTicketNo())) {
                payload.setExternalTicketNo(byTicketNo.getExternalTicketNo());
            }
        } else {
            WaterTicketDispatch byExternal = findDispatch(null, id);
            if (byExternal != null) {
                payload.setTicketNo(byExternal.getTicketNo());
                payload.setExternalTicketNo(byExternal.getExternalTicketNo());
            } else {
                payload.setTicketNo(id);
                payload.setExternalTicketNo(id);
            }
        }
        payload.setStatus(body.getResponseState().trim());
        payload.setUpdatedAt(normalizeHotlineUpdateTime(body.getResponseUpdateTime()));
        return payload;
    }

    /** yyyyMMddHHmmss → yyyy-MM-dd HH:mm:ss；已是标准格式则原样 */
    private static String normalizeHotlineUpdateTime(String raw) {
        if (!StringUtils.hasText(raw)) {
            return LocalDateTime.now().format(TS);
        }
        String text = raw.trim();
        if (text.length() == 14 && text.chars().allMatch(Character::isDigit)) {
            return text.substring(0, 4) + "-" + text.substring(4, 6) + "-" + text.substring(6, 8)
                + " " + text.substring(8, 10) + ":" + text.substring(10, 12) + ":" + text.substring(12, 14);
        }
        return text;
    }

    @Transactional(rollbackFor = Exception.class)
    public WaterDtos.DispatchStatusView mockAdvance(String ticketNo) {
        WaterIntegrationConfig config = requireConfig();
        if (!isMock(config)) {
            throw new ServiceException("仅 MOCK 模式支持模拟推进");
        }
        WaterTicketDispatch local = findDispatch(ticketNo, null);
        if (local == null) {
            throw new ServiceException("尚未推送，无二级状态可推进");
        }
        WaterDtos.DispatchStatusView advanced = mockClient.advance(toDispatchView(local));
        return persistDispatchFromRemote(advanced, true);
    }

    public WaterDtos.ProbeResult probe(String apiKey) {
        return probe(apiKey, Map.of());
    }

    public WaterDtos.ProbeResult probe(String apiKey, Map<String, Object> rawParams) {
        long start = System.currentTimeMillis();
        WaterIntegrationConfig config = requireConfig();
        WaterDtos.ProbeResult result = new WaterDtos.ProbeResult();
        result.setMode(config.getMode());
        result.setApiKey(apiKey);
        Map<String, Object> params = rawParams == null ? Map.of() : rawParams;
        result.setRequest(params);
        try {
            Object sample = switch (apiKey) {
                case "accountByPhone" -> accountByPhone(param(params, "phone", "13909710001"), null);
                case "accountProfile" -> accountProfile(param(params, "accountNo", "0101028831"), null);
                case "billing" -> billing(param(params, "accountNo", "0101028831"),
                    param(params, "channel", "CALLCENTER"), null);
                case "pay" -> pay(param(params, "accountNo", "0101028831"), null);
                case "waterBill" -> waterBill(param(params, "accountNo", "0101028831"), null);
                case "outage" -> outage(param(params, "accountNo", "0101028831"), null);
                case "outageMap", "affectedUsersGis" -> waterOutageService.mapUrl();
                case "departments" -> departments();
                case "departmentSuggest" -> {
                    WaterDtos.DepartmentSuggestRequest req = new WaterDtos.DepartmentSuggestRequest();
                    req.setBizCategory(param(params, "bizCategory", "业务报修"));
                    req.setBizTopic(param(params, "bizTopic", "管道故障"));
                    req.setAddress(param(params, "address", "城东区朝阳西路慢车道"));
                    req.setDistrict(param(params, "district", ""));
                    req.setAccountNo(param(params, "accountNo", ""));
                    req.setIssueDescription(param(params, "issueDescription", "管道冒水约两小时"));
                    req.setSummary(param(params, "summary", ""));
                    req.setUrgency(param(params, "urgency", "紧急"));
                    yield suggestDepartment(req);
                }
                case "ticketPush" -> {
                    WaterDtos.TicketPushRequest req = new WaterDtos.TicketPushRequest();
                    req.setTicketNo(param(params, "ticketNo", "PROBE" + System.currentTimeMillis() % 100000000));
                    req.setCallerNumber(param(params, "callerNumber", "13909710001"));
                    req.setAccountNo(param(params, "accountNo", "0101028831"));
                    req.setAddress(param(params, "address", "城东区五四大街12号"));
                    req.setContactName(param(params, "contactName", "张三"));
                    req.setDistrict(param(params, "district", "城东区"));
                    req.setCallSource(param(params, "callSource", "USER"));
                    req.setBizCategory(param(params, "bizCategory", "业务报修"));
                    req.setBizTopic(param(params, "bizTopic", "管道故障"));
                    req.setIssueDescription(param(params, "issueDescription", "配置页连通性试推送"));
                    req.setUrgency(param(params, "urgency", "一般"));
                    req.setSuggestedDeptCode(param(params, "suggestedDeptCode", "D220"));
                    req.setSuggestedDeptName(param(params, "suggestedDeptName", "管网管理部"));
                    req.setRecordingUrl(blankToNull(param(params, "recordingUrl", "")));
                    yield pushTicket(req);
                }
                case "ticketStatus" -> queryStatus(
                    param(params, "ticketNo", "DEMO0001"),
                    blankToNull(param(params, "externalTicketNo", "")));
                case "ticketUrge", "ticketResend", "ticketFollow" ->
                    throw new ServiceException("管网二级仅提供创建、查询、终止接口，不支持" + apiKey);
                case "ticketTerminate" -> {
                    WaterDtos.TicketSecondaryOpRequest req = new WaterDtos.TicketSecondaryOpRequest();
                    String op = "TERMINATE";
                    req.setOpType(param(params, "opType", op));
                    req.setTicketNo(param(params, "ticketNo", "DEMO0001"));
                    req.setExternalTicketNo(param(params, "externalTicketNo", "W2-DEMO0001"));
                    req.setCallerNumber(param(params, "callerNumber", "13909710001"));
                    req.setBizCategory(param(params, "bizCategory", "业务咨询"));
                    req.setBizTopic(param(params, "bizTopic", "停水信息查询"));
                    req.setDistrict(param(params, "district", "城东区"));
                    req.setSuggestedDeptCode(param(params, "suggestedDeptCode", "D220"));
                    req.setSuggestedDeptName(param(params, "suggestedDeptName", "管网管理部"));
                    req.setContent(param(params, "content", "配置页试调二次操作"));
                    yield pushSecondaryOp(req);
                }
                case "ticketCallback" -> {
                    WaterDtos.HotlineSynOrderStateRequest body = new WaterDtos.HotlineSynOrderStateRequest();
                    body.setResponseID(param(params, "responseID", param(params, "ticketNo", "DEMO0001")));
                    body.setResponseState(param(params, "responseState", param(params, "status", "已签收")));
                    String updateTime = param(params, "responseUpdateTime", "");
                    if (!StringUtils.hasText(updateTime)) {
                        updateTime = LocalDateTime.now().format(HOTLINE_TS);
                    }
                    body.setResponseUpdateTime(updateTime);
                    ensureEnabled(config, "ticketCallback");
                    yield persistDispatchFromRemote(mapHotlineSynOrderState(body), true);
                }
                default -> throw new ServiceException("未知接口: " + apiKey);
            };
            result.setOk(true);
            result.setMessage("试调成功");
            result.setSample(sample);
        } catch (Exception e) {
            result.setOk(false);
            result.setMessage(e.getMessage() == null ? "试调失败" : e.getMessage());
        }
        result.setElapsedMs((int) (System.currentTimeMillis() - start));
        return result;
    }

    private String param(Map<String, Object> params, String key, String defaultValue) {
        Object value = params.get(key);
        if (value == null) {
            return defaultValue;
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() ? defaultValue : text;
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private void upsertDispatchAfterPush(Ticket ticket, WaterDtos.TicketPushRequest request, WaterDtos.TicketPushResult result) {
        WaterTicketDispatch existing = findDispatch(request.getTicketNo(), result.getExternalTicketNo());
        Date now = new Date();
        if (existing == null) {
            existing = new WaterTicketDispatch();
            existing.setTicketId(ticket == null ? request.getTicketId() : ticket.getId());
            existing.setTicketNo(request.getTicketNo());
            existing.setExternalTicketNo(result.getExternalTicketNo());
            existing.setDispatchStatus("待签收");
            existing.setPendingSignDept(request.getSuggestedDeptName());
            existing.setAssignDept(request.getSuggestedDeptName());
            existing.setPushedAt(now);
            existing.setRawJson(JsonUtils.toJsonString(result));
            dispatchMapper.insert(existing);
        } else {
            existing.setDispatchStatus("待签收");
            existing.setPushedAt(now);
            existing.setExternalTicketNo(result.getExternalTicketNo());
            if (StringUtils.hasText(request.getSuggestedDeptName())) {
                existing.setPendingSignDept(request.getSuggestedDeptName());
                if (!StringUtils.hasText(existing.getAssignDept())) {
                    existing.setAssignDept(request.getSuggestedDeptName());
                }
            }
            if (ticket != null) {
                existing.setTicketId(ticket.getId());
            }
            dispatchMapper.updateById(existing);
        }
        if (ticket != null) {
            ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
                .eq(Ticket::getId, ticket.getId())
                .set(Ticket::getExternalTicketNo, result.getExternalTicketNo())
                .set(Ticket::getTicketKind, "formal")
                .set(StringUtils.hasText(request.getAccountNo()), Ticket::getAccountNo, request.getAccountNo())
                .set(StringUtils.hasText(request.getSuggestedDeptCode()), Ticket::getAssignDeptCode, request.getSuggestedDeptCode())
                .set(StringUtils.hasText(request.getSuggestedDeptName()), Ticket::getAssignDeptName, request.getSuggestedDeptName()));
        }
    }

    private WaterDtos.DispatchStatusView persistDispatchFromRemote(WaterDtos.DispatchStatusView remote, boolean fromCallback) {
        return persistDispatchFromRemote(remote, fromCallback, false);
    }

    private WaterDtos.DispatchStatusView persistDispatchFromRemote(WaterDtos.DispatchStatusView remote, boolean fromCallback,
                                                                 boolean allowSample) {
        if (remote == null) {
            throw new ServiceException("无状态数据");
        }
        WaterTicketDispatch entity = findDispatch(remote.getTicketNo(), remote.getExternalTicketNo());
        boolean insert = entity == null;
        if (insert) {
            entity = new WaterTicketDispatch();
            entity.setTicketNo(remote.getTicketNo());
            entity.setExternalTicketNo(StringUtils.hasText(remote.getExternalTicketNo())
                ? remote.getExternalTicketNo() : "W2-" + remote.getTicketNo());
        }
        applyViewToEntity(entity, remote);
        Date now = new Date();
        if (fromCallback) {
            entity.setLastCallbackAt(now);
        } else {
            entity.setLastQueryAt(now);
        }
        entity.setRawJson(JsonUtils.toJsonString(remote));
        Ticket ticket = findTicketByNo(entity.getTicketNo());
        if (ticket != null) {
            entity.setTicketId(ticket.getId());
            String status = entity.getDispatchStatus();
            boolean closedLike = org.dromara.customer.water.domain.WaterDispatchStatuses.isClosed(status);
            // 二级状态到达配置节点后，配置的判定字段有值再走智能体分流
            boolean stageReady = waterVisitPolicyService.isVisitTriggerReady(status);
            boolean shouldSuggest = WaterVisitSupport.isVisitUnset(ticket.getVisitMode())
                && stageReady
                && waterVisitPolicyService.hasJudgeFieldValue(entity);
            WaterVisitPolicyDtos.DecisionView decision = shouldSuggest ? waterVisitPolicyService.decide(ticket, entity) : null;
            String visitMode = decision == null ? null : WaterVisitSupport.normalizeChannel(decision.getChannel());
            LambdaUpdateWrapper<Ticket> ticketUpdate = new LambdaUpdateWrapper<Ticket>()
                .eq(Ticket::getId, ticket.getId())
                .set(Ticket::getExternalTicketNo, entity.getExternalTicketNo());
            if (visitMode != null && decision != null) {
                ticketUpdate.set(Ticket::getVisitMode, visitMode);
                appendAutoVisitEvent(ticket, visitMode, decision.getReason(), status);
            }
            boolean becomingResolved = closedLike
                && ticket.getTicketStatus() != null
                && ticket.getTicketStatus() != org.dromara.customer.ticket.domain.TicketStatus.CLOSED
                && ticket.getTicketStatus() != org.dromara.customer.ticket.domain.TicketStatus.RESOLVED;
            if (becomingResolved) {
                ticketUpdate.set(Ticket::getTicketStatus, org.dromara.customer.ticket.domain.TicketStatus.RESOLVED)
                    .set(Ticket::getResolvedAt, now);
            }
            ticketMapper.update(null, ticketUpdate);
            // 上报节点判定为智能体后即可入队；办结时若尚未入队再补一次（幂等）
            String armedMode = visitMode != null ? visitMode : ticket.getVisitMode();
            boolean shouldArmAi = armedMode != null && "AI".equalsIgnoreCase(armedMode.trim())
                && (visitMode != null || becomingResolved);
            if (shouldArmAi) {
                eventPublisher.publishEvent(new TicketAiVisitArmRequested(TenantHelper.getTenantId(), ticket.getId()));
            }
        }
        if (insert) {
            dispatchMapper.insert(entity);
        } else {
            dispatchMapper.updateById(entity);
        }
        if (allowSample && ticket != null && (WaterDispatchStatuses.CLOSED.equals(entity.getDispatchStatus())
            || WaterDispatchStatuses.CLOSED_ALT.equals(entity.getDispatchStatus()))) {
            eventPublisher.publishEvent(new TicketSampleRequested(ticket.getTenantId(), ticket.getId()));
        }
        return toDispatchView(entity);
    }

    private void applyViewToEntity(WaterTicketDispatch entity, WaterDtos.DispatchStatusView view) {
        if (StringUtils.hasText(view.getStatus())) {
            entity.setDispatchStatus(view.getStatus());
        }
        entity.setPendingSignDept(first(view.getPendingSignDept(), entity.getPendingSignDept()));
        entity.setSignDept(first(view.getSignDept(), entity.getSignDept()));
        entity.setSignPerson(first(view.getSignPerson(), entity.getSignPerson()));
        entity.setSignTime(parseDate(view.getSignTime(), entity.getSignTime()));
        entity.setAssignDept(first(view.getAssignDept(), entity.getAssignDept()));
        entity.setAssignTime(parseDate(view.getAssignTime(), entity.getAssignTime()));
        entity.setResponsiblePerson(first(view.getResponsiblePerson(), entity.getResponsiblePerson()));
        entity.setResponsiblePhone(first(view.getResponsiblePhone(), entity.getResponsiblePhone()));
        entity.setExpectedArrivalTime(parseDate(view.getExpectedArrivalTime(), entity.getExpectedArrivalTime()));
        entity.setExpectedArrivalNote(first(view.getExpectedArrivalNote(), entity.getExpectedArrivalNote()));
        entity.setExpectedArrivalSystemTime(parseDate(view.getExpectedArrivalSystemTime(), entity.getExpectedArrivalSystemTime()));
        entity.setActualArrivalTime(parseDate(view.getActualArrivalTime(), entity.getActualArrivalTime()));
        entity.setActualArrivalSystemTime(parseDate(view.getActualArrivalSystemTime(), entity.getActualArrivalSystemTime()));
        entity.setEventCause(first(view.getEventCause(), entity.getEventCause()));
        entity.setHandleMeasure(first(view.getHandleMeasure(), entity.getHandleMeasure()));
        entity.setHandleResult(first(view.getHandleResult(), entity.getHandleResult()));
        entity.setAttachments(first(view.getAttachments(), entity.getAttachments()));
        entity.setReportTime(parseDate(view.getReportTime(), entity.getReportTime()));
        entity.setReporter(first(view.getReporter(), entity.getReporter()));
        entity.setArrivalOnTime(first(view.getArrivalOnTime(), entity.getArrivalOnTime()));
        entity.setOvertime(first(view.getOvertime(), entity.getOvertime()));
        entity.setQualified(first(view.getQualified(), entity.getQualified()));
        entity.setResent(first(view.getResent(), entity.getResent()));
        entity.setIsTerminated(first(view.getTerminated(), entity.getIsTerminated()));
        entity.setUrged(first(view.getUrged(), entity.getUrged()));
        entity.setMisjudged(first(view.getMisjudged(), entity.getMisjudged()));
        entity.setCloseTime(parseDate(view.getCloseTime(), entity.getCloseTime()));
        entity.setCloser(first(view.getCloser(), entity.getCloser()));
        if (view.getWorkHours() != null) {
            entity.setWorkHours(view.getWorkHours());
        }
        entity.setSatisfaction(first(view.getSatisfaction(), entity.getSatisfaction()));
        entity.setResponsibility(first(view.getResponsibility(), entity.getResponsibility()));
        entity.setUserOpinion(first(view.getUserOpinion(), entity.getUserOpinion()));
        entity.setRemark(first(view.getRemark(), entity.getRemark()));
        if (view.getFollowUps() != null) {
            entity.setEventsJson(JsonUtils.toJsonString(view.getFollowUps()));
        }
        // 对方未回写时，按 PDF 脚注规则本地补齐：进场 1 小时、超时按上报相对发单
        fillArrivalAndOvertimeFlags(entity);
        // 未签收部门缺省用转办/签收部门
        if (!StringUtils.hasText(entity.getPendingSignDept())) {
            entity.setPendingSignDept(first(entity.getSignDept(), entity.getAssignDept()));
        }
        if (!StringUtils.hasText(entity.getAssignDept()) && StringUtils.hasText(entity.getSignDept())) {
            entity.setAssignDept(entity.getSignDept());
        }
    }

    private void fillArrivalAndOvertimeFlags(WaterTicketDispatch entity) {
        Date pushAnchor = entity.getPushedAt() != null ? entity.getPushedAt() : entity.getAssignTime();
        Date arrivalSys = entity.getActualArrivalSystemTime() != null
            ? entity.getActualArrivalSystemTime()
            : entity.getActualArrivalTime();
        if (!StringUtils.hasText(entity.getArrivalOnTime()) && pushAnchor != null && arrivalSys != null) {
            long minutes = Math.abs(arrivalSys.getTime() - pushAnchor.getTime()) / 60_000L;
            entity.setArrivalOnTime(minutes <= 60 ? "及时" : "未及时");
        }
        Date reportAt = entity.getReportTime() != null ? entity.getReportTime() : entity.getCloseTime();
        if (!StringUtils.hasText(entity.getOvertime()) && pushAnchor != null && reportAt != null) {
            // 无客服录入时限时：超过 24 小时视为超时（对方有值时不覆盖）
            long hours = Math.abs(reportAt.getTime() - pushAnchor.getTime()) / 3_600_000L;
            entity.setOvertime(hours <= 24 ? "未超时" : "超时");
        }
    }

    private WaterDtos.DispatchStatusView toDispatchView(WaterTicketDispatch entity) {
        WaterDtos.DispatchStatusView view = new WaterDtos.DispatchStatusView();
        view.setTicketId(entity.getTicketId());
        view.setTicketNo(entity.getTicketNo());
        view.setExternalTicketNo(entity.getExternalTicketNo());
        view.setStatus(entity.getDispatchStatus());
        view.setPendingSignDept(entity.getPendingSignDept());
        view.setSignDept(entity.getSignDept());
        view.setSignPerson(entity.getSignPerson());
        view.setSignTime(formatDate(entity.getSignTime()));
        view.setAssignDept(entity.getAssignDept());
        view.setAssignTime(formatDate(entity.getAssignTime()));
        view.setResponsiblePerson(entity.getResponsiblePerson());
        view.setResponsiblePhone(entity.getResponsiblePhone());
        view.setExpectedArrivalTime(formatDate(entity.getExpectedArrivalTime()));
        view.setExpectedArrivalNote(entity.getExpectedArrivalNote());
        view.setExpectedArrivalSystemTime(formatDate(entity.getExpectedArrivalSystemTime()));
        view.setActualArrivalTime(formatDate(entity.getActualArrivalTime()));
        view.setActualArrivalSystemTime(formatDate(entity.getActualArrivalSystemTime()));
        view.setEventCause(entity.getEventCause());
        view.setHandleMeasure(entity.getHandleMeasure());
        view.setHandleResult(entity.getHandleResult());
        view.setAttachments(entity.getAttachments());
        view.setReportTime(formatDate(entity.getReportTime()));
        view.setReporter(entity.getReporter());
        view.setArrivalOnTime(entity.getArrivalOnTime());
        view.setOvertime(entity.getOvertime());
        view.setQualified(entity.getQualified());
        view.setResent(entity.getResent());
        view.setTerminated(entity.getIsTerminated());
        view.setUrged(entity.getUrged());
        view.setMisjudged(entity.getMisjudged());
        view.setCloseTime(formatDate(entity.getCloseTime()));
        view.setCloser(entity.getCloser());
        view.setWorkHours(entity.getWorkHours());
        view.setSatisfaction(entity.getSatisfaction());
        view.setResponsibility(entity.getResponsibility());
        view.setUserOpinion(entity.getUserOpinion());
        view.setRemark(entity.getRemark());
        view.setFollowUps(parseFollowUps(entity.getEventsJson()));
        Date updated = entity.getUpdateTime() != null ? entity.getUpdateTime() : entity.getCreateTime();
        view.setUpdatedAt(formatDate(updated));
        return view;
    }

    private java.util.List<WaterDtos.DispatchFollowUpItem> parseFollowUps(String eventsJson) {
        if (!StringUtils.hasText(eventsJson)) {
            return java.util.List.of();
        }
        try {
            java.util.List<WaterDtos.DispatchFollowUpItem> items =
                JsonUtils.parseArray(eventsJson, WaterDtos.DispatchFollowUpItem.class);
            return items == null ? java.util.List.of() : items;
        } catch (Exception ignored) {
            return java.util.List.of();
        }
    }

    private WaterTicketDispatch findDispatch(String ticketNo, String externalTicketNo) {
        LambdaQueryWrapper<WaterTicketDispatch> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(externalTicketNo)) {
            wrapper.eq(WaterTicketDispatch::getExternalTicketNo, externalTicketNo);
        } else if (StringUtils.hasText(ticketNo)) {
            wrapper.eq(WaterTicketDispatch::getTicketNo, ticketNo);
        } else {
            return null;
        }
        wrapper.last("LIMIT 1");
        return dispatchMapper.selectOne(wrapper);
    }

    private Ticket findTicketByNo(String ticketNo) {
        if (!StringUtils.hasText(ticketNo)) {
            return null;
        }
        return ticketMapper.selectOne(new LambdaQueryWrapper<Ticket>()
            .eq(Ticket::getTicketNo, ticketNo)
            .last("LIMIT 1"));
    }

    private void writeQueryLog(String queryType, String phone, String accountNo, WaterDtos.QueryContext ctx,
                               String resultCode, boolean hit, int elapsedMs, Object detail) {
        WaterQueryLog log = new WaterQueryLog();
        log.setQueryType(queryType);
        log.setPhone(phone);
        log.setAccountNo(accountNo);
        log.setResultCode(resultCode);
        log.setHit(hit);
        log.setElapsedMs(elapsedMs);
        if (ctx != null) {
            log.setSourceCallId(ctx.getSourceCallId());
            log.setDistrict(ctx.getDistrict());
            if (!StringUtils.hasText(log.getPhone())) {
                log.setPhone(ctx.getPhone());
            }
        }
        try {
            if (LoginHelper.isLogin()) {
                log.setAgentUserId(LoginHelper.getUserId());
            }
        } catch (Exception ignored) {
            // anonymous probe
        }
        if (detail != null) {
            log.setDetailJson(JsonUtils.toJsonString(detail));
        }
        queryLogMapper.insert(log);
    }

    private WaterIntegrationConfig requireConfig() {
        WaterIntegrationConfig config = configMapper.selectOne(new LambdaQueryWrapper<WaterIntegrationConfig>().last("LIMIT 1"));
        if (config != null) {
            config.setEndpointsJson(JsonUtils.toJsonString(mergeEndpoints(httpClient.parseEndpoints(config.getEndpointsJson()))));
            return config;
        }
        config = new WaterIntegrationConfig();
        config.setMode("REAL");
        config.setBaseUrl("https://water-customer.example.com/api");
        config.setTimeoutMs(8000);
        config.setAuthType("BEARER");
        config.setEndpointsJson(JsonUtils.toJsonString(WaterDefaults.endpoints()));
        config.setPlatformsJson(JsonUtils.toJsonString(WaterDefaults.platforms()));
        config.setForceHumanRulesJson(JsonUtils.toJsonString(WaterDefaults.forceHumanRules()));
        configMapper.insert(config);
        return config;
    }

    private WaterDtos.ConfigView toView(WaterIntegrationConfig config) {
        WaterDtos.ConfigView view = new WaterDtos.ConfigView();
        view.setMode(config.getMode());
        view.setBaseUrl(config.getBaseUrl());
        view.setTimeoutMs(config.getTimeoutMs());
        view.setAuthType(config.getAuthType());
        boolean authSet = StringUtils.hasText(config.getAuthSecret());
        boolean cbSet = StringUtils.hasText(config.getCallbackSecret());
        view.setAuthSecretSet(authSet);
        view.setCallbackSecretSet(cbSet);
        view.setAuthSecret(authSet ? SECRET_MASK : "");
        view.setCallbackSecret(cbSet ? SECRET_MASK : "");
        view.setPlatforms(maskPlatforms(parsePlatforms(config.getPlatformsJson())));
        view.setEndpoints(mergeEndpoints(httpClient.parseEndpoints(config.getEndpointsJson())));
        view.setForceHumanRules(parseForceHumanRules(config.getForceHumanRulesJson()));
        view.setUpdatedAt(formatDate(config.getUpdateTime() != null ? config.getUpdateTime() : config.getCreateTime()));
        return view;
    }

    private List<WaterDtos.PlatformConfig> parsePlatforms(String json) {
        if (!StringUtils.hasText(json)) {
            return new ArrayList<>(WaterDefaults.platforms());
        }
        try {
            List<WaterDtos.PlatformConfig> parsed = JsonUtils.parseArray(json, WaterDtos.PlatformConfig.class);
            if (parsed == null || parsed.isEmpty()) {
                return new ArrayList<>(WaterDefaults.platforms());
            }
            return mergePlatforms(parsed, json);
        } catch (Exception ignored) {
            return new ArrayList<>(WaterDefaults.platforms());
        }
    }

    private List<WaterDtos.PlatformConfig> mergePlatforms(List<WaterDtos.PlatformConfig> incoming, String previousJson) {
        Map<String, WaterDtos.PlatformConfig> previous = new java.util.LinkedHashMap<>();
        if (StringUtils.hasText(previousJson)) {
            try {
                List<WaterDtos.PlatformConfig> old = JsonUtils.parseArray(previousJson, WaterDtos.PlatformConfig.class);
                if (old != null) {
                    for (WaterDtos.PlatformConfig item : old) {
                        if (item != null && StringUtils.hasText(item.getCode())) {
                            previous.put(item.getCode(), item);
                        }
                    }
                }
            } catch (Exception ignored) {
                // ignore
            }
        }
        Map<String, WaterDtos.PlatformConfig> defaults = new java.util.LinkedHashMap<>();
        for (WaterDtos.PlatformConfig item : WaterDefaults.platforms()) {
            defaults.put(item.getCode(), item);
        }
        List<WaterDtos.PlatformConfig> source = incoming == null || incoming.isEmpty()
            ? new ArrayList<>(defaults.values())
            : incoming;
        List<WaterDtos.PlatformConfig> result = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (WaterDtos.PlatformConfig item : source) {
            if (item == null || !StringUtils.hasText(item.getCode())) {
                continue;
            }
            String code = item.getCode().trim();
            if (!seen.add(code)) {
                continue;
            }
            WaterDtos.PlatformConfig base = defaults.getOrDefault(code, previous.getOrDefault(code, item));
            WaterDtos.PlatformConfig old = previous.get(code);
            WaterDtos.PlatformConfig merged = new WaterDtos.PlatformConfig();
            merged.setCode(code);
            merged.setName(StringUtils.hasText(item.getName()) ? item.getName().trim() : base.getName());
            merged.setEnabled(item.getEnabled() == null || item.getEnabled());
            merged.setBaseUrl(item.getBaseUrl() == null ? "" : item.getBaseUrl().trim());
            merged.setTimeoutMs(item.getTimeoutMs() == null ? (base.getTimeoutMs() == null ? 8000 : base.getTimeoutMs()) : item.getTimeoutMs());
            String authType = StringUtils.hasText(item.getAuthType()) ? item.getAuthType().trim().toUpperCase() : "BEARER";
            merged.setAuthType(authType);
            if (StringUtils.hasText(item.getAuthSecret()) && !SECRET_MASK.equals(item.getAuthSecret())) {
                merged.setAuthSecret(item.getAuthSecret().trim());
            } else if (old != null) {
                merged.setAuthSecret(old.getAuthSecret());
            } else {
                merged.setAuthSecret(null);
            }
            merged.setUsername(item.getUsername() == null ? "" : item.getUsername().trim());
            if (StringUtils.hasText(item.getPassword()) && !SECRET_MASK.equals(item.getPassword())) {
                merged.setPassword(item.getPassword().trim());
            } else if (old != null) {
                merged.setPassword(old.getPassword());
            } else {
                merged.setPassword(null);
            }
            merged.setTokenUrl(item.getTokenUrl() == null ? "" : item.getTokenUrl().trim());
            merged.setRemark(item.getRemark() == null ? "" : item.getRemark().trim());
            normalizePipePlatform(merged);
            result.add(merged);
        }
        // 补齐新增默认平台（如 GIS），避免老配置读不到
        for (WaterDtos.PlatformConfig def : defaults.values()) {
            if (def == null || !StringUtils.hasText(def.getCode()) || !seen.add(def.getCode())) {
                continue;
            }
            WaterDtos.PlatformConfig old = previous.get(def.getCode());
            if (old != null) {
                normalizePipePlatform(old);
                result.add(old);
            } else {
                result.add(def);
            }
        }
        if (result.isEmpty()) {
            return new ArrayList<>(WaterDefaults.platforms());
        }
        return result;
    }

    /** 老配置里的 UniBPM 备注迁到新文档 customize-api，保留已填流程编码和创建人。 */
    private void normalizePipePlatform(WaterDtos.PlatformConfig item) {
        if (item == null || !"PIPE".equals(item.getCode())) {
            return;
        }
        if (!StringUtils.hasText(item.getName()) || item.getName().contains("UniBPM")) {
            item.setName("管网二级");
        }
        Map<String, Object> remark = new java.util.LinkedHashMap<>();
        if (StringUtils.hasText(item.getRemark()) && item.getRemark().trim().startsWith("{")) {
            try {
                Object parsed = JsonUtils.parseObject(item.getRemark(), Object.class);
                if (parsed instanceof Map<?, ?> map) {
                    map.forEach((k, v) -> {
                        if (k != null) {
                            remark.put(String.valueOf(k), v);
                        }
                    });
                }
            } catch (Exception ignored) {
                // 非 JSON 备注直接换成默认
            }
        }
        Object processId = remark.get("processId");
        if (processId == null || !StringUtils.hasText(String.valueOf(processId))) {
            Object processCode = remark.get("processCode");
            if (processCode != null && StringUtils.hasText(String.valueOf(processCode))) {
                remark.put("processId", String.valueOf(processCode).trim());
            } else {
                remark.put("processId", "");
            }
        }
        if (remark.get("creatorId") == null) {
            remark.put("creatorId", "");
        }
        if (remark.get("creatorName") == null || !StringUtils.hasText(String.valueOf(remark.get("creatorName")))) {
            remark.put("creatorName", "智能客服");
        }
        remark.put("adapter", "customize");
        item.setRemark(JsonUtils.toJsonString(remark));
    }

    private List<WaterDtos.PlatformConfig> maskPlatforms(List<WaterDtos.PlatformConfig> platforms) {
        List<WaterDtos.PlatformConfig> list = new ArrayList<>();
        for (WaterDtos.PlatformConfig item : platforms) {
            WaterDtos.PlatformConfig view = new WaterDtos.PlatformConfig();
            view.setCode(item.getCode());
            view.setName(item.getName());
            view.setEnabled(item.getEnabled());
            view.setBaseUrl(item.getBaseUrl());
            view.setTimeoutMs(item.getTimeoutMs());
            view.setAuthType(item.getAuthType());
            boolean authSet = StringUtils.hasText(item.getAuthSecret());
            boolean pwdSet = StringUtils.hasText(item.getPassword());
            view.setAuthSecretSet(authSet);
            view.setPasswordSet(pwdSet);
            view.setAuthSecret(authSet ? SECRET_MASK : "");
            view.setPassword(pwdSet ? SECRET_MASK : "");
            view.setUsername(item.getUsername());
            view.setTokenUrl(item.getTokenUrl());
            view.setRemark(item.getRemark());
            list.add(view);
        }
        return list;
    }

    private List<WaterDtos.ForceHumanRule> parseForceHumanRules(String json) {
        if (!StringUtils.hasText(json)) {
            return new ArrayList<>(WaterDefaults.forceHumanRules());
        }
        try {
            List<WaterDtos.ForceHumanRule> parsed = JsonUtils.parseArray(json, WaterDtos.ForceHumanRule.class);
            if (parsed == null || parsed.isEmpty()) {
                return new ArrayList<>(WaterDefaults.forceHumanRules());
            }
            return sanitizeForceHumanRules(parsed);
        } catch (Exception ignored) {
            return new ArrayList<>(WaterDefaults.forceHumanRules());
        }
    }

    private List<WaterDtos.ForceHumanRule> sanitizeForceHumanRules(List<WaterDtos.ForceHumanRule> incoming) {
        List<WaterDtos.ForceHumanRule> list = new ArrayList<>();
        for (WaterDtos.ForceHumanRule item : incoming) {
            if (item == null || !StringUtils.hasText(item.getPattern())) {
                continue;
            }
            WaterDtos.ForceHumanRule rule = new WaterDtos.ForceHumanRule();
            rule.setEnabled(item.getEnabled() == null || item.getEnabled());
            String field = item.getMatchField() == null ? "ANY" : item.getMatchField().trim().toUpperCase();
            if (!List.of("CALLER", "CALLED", "ANY").contains(field)) {
                field = "ANY";
            }
            rule.setMatchField(field);
            rule.setPattern(item.getPattern().trim());
            String source = StringUtils.hasText(item.getCallSource()) ? item.getCallSource().trim().toUpperCase() : "USER";
            rule.setCallSource(source);
            rule.setLabel(StringUtils.hasText(item.getLabel()) ? item.getLabel().trim() : callSourceLabel(source));
            rule.setHint(item.getHint());
            list.add(rule);
        }
        return list.isEmpty() ? new ArrayList<>(WaterDefaults.forceHumanRules()) : list;
    }

    private WaterDtos.ForceHumanRule matchForceHumanRule(String caller, String called) {
        for (WaterDtos.ForceHumanRule rule : parseForceHumanRules(requireConfig().getForceHumanRulesJson())) {
            if (rule.getEnabled() != null && !rule.getEnabled()) {
                continue;
            }
            String field = rule.getMatchField() == null ? "ANY" : rule.getMatchField();
            boolean hit = switch (field) {
                case "CALLER" -> numberMatches(caller, rule.getPattern());
                case "CALLED" -> numberMatches(called, rule.getPattern());
                default -> numberMatches(caller, rule.getPattern()) || numberMatches(called, rule.getPattern());
            };
            if (hit) {
                return rule;
            }
        }
        return null;
    }

    private boolean numberMatches(String number, String pattern) {
        if (!StringUtils.hasText(number) || !StringUtils.hasText(pattern)) {
            return false;
        }
        String value = number.trim();
        String expr = pattern.trim();
        if (expr.startsWith("regex:")) {
            try {
                return Pattern.compile(expr.substring("regex:".length()), Pattern.CASE_INSENSITIVE).matcher(value).find();
            } catch (Exception ignored) {
                return false;
            }
        }
        return value.contains(expr);
    }

    private String callSourceLabel(String source) {
        return waterVisitLexicon.callSourceLabel(source);
    }

    private String transferReasonText(String failureReason) {
        if (!StringUtils.hasText(failureReason)) {
            return null;
        }
        String reason = failureReason.trim();
        if (reason.contains("TRANSFER") || reason.contains("转人工")) {
            return "智能客服已转人工：" + reason;
        }
        return reason;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseDraftForm(String json) {
        if (!StringUtils.hasText(json)) {
            return Map.of();
        }
        try {
            Map<String, Object> map = JsonUtils.parseObject(json, Map.class);
            return map == null ? Map.of() : map;
        } catch (Exception ignored) {
            return Map.of();
        }
    }

    private String textOf(Map<String, Object> form, String... keys) {
        if (form == null || form.isEmpty()) {
            return null;
        }
        for (String key : keys) {
            if (!StringUtils.hasText(key)) {
                continue;
            }
            Object value = form.get(key);
            if (value == null) {
                continue;
            }
            String text = String.valueOf(value).trim();
            if (!text.isEmpty() && !"null".equalsIgnoreCase(text)) {
                return text;
            }
        }
        return null;
    }

    /** 优先读 routing_policy 配置的 fieldCode，再回退稳定英文键 */
    private String textOfMapped(Map<String, Object> form, String mappedFieldCode, String... fallbackKeys) {
        if (StringUtils.hasText(mappedFieldCode)) {
            String mapped = textOf(form, mappedFieldCode.trim());
            if (StringUtils.hasText(mapped)) {
                return mapped;
            }
        }
        return textOf(form, fallbackKeys);
    }

    private List<WaterDtos.EndpointConfig> mergeEndpoints(List<WaterDtos.EndpointConfig> incoming) {
        Map<String, WaterDtos.EndpointConfig> defaults = new java.util.LinkedHashMap<>();
        for (WaterDtos.EndpointConfig item : WaterDefaults.endpoints()) {
            defaults.put(item.getKey(), item);
        }
        for (WaterDtos.EndpointConfig item : incoming) {
            if (item == null || !StringUtils.hasText(item.getKey())) {
                continue;
            }
            WaterDtos.EndpointConfig base = defaults.getOrDefault(item.getKey(), item);
            WaterDtos.EndpointConfig merged = new WaterDtos.EndpointConfig();
            merged.setKey(item.getKey());
            merged.setEnabled(item.getEnabled() == null || item.getEnabled());
            // 管网热线接口以文档默认为准，避免旧 UniBPM /tickets/* 占位地址
            if ("ticketCallback".equals(item.getKey()) || "ticketPush".equals(item.getKey())
                || "ticketTerminate".equals(item.getKey()) || "ticketStatus".equals(item.getKey())
                || "ticketUrge".equals(item.getKey()) || "ticketResend".equals(item.getKey())
                || "ticketFollow".equals(item.getKey())) {
                merged.setName(StringUtils.hasText(base.getName()) ? base.getName() : item.getName());
                merged.setPath(StringUtils.hasText(base.getPath()) ? base.getPath() : item.getPath());
                merged.setDirection(StringUtils.hasText(base.getDirection()) ? base.getDirection() : item.getDirection());
                merged.setEnabled(base.getEnabled() == null || base.getEnabled());
                if (StringUtils.hasText(base.getPlatformCode())) {
                    merged.setPlatformCode(base.getPlatformCode());
                } else {
                    merged.setPlatformCode(StringUtils.hasText(item.getPlatformCode()) ? item.getPlatformCode().trim() : null);
                }
            } else if ("accountByPhone".equals(item.getKey()) && isPlaceholderPhoneLookup(item)) {
                merged.setName(StringUtils.hasText(base.getName()) ? base.getName() : item.getName());
                merged.setPath(base.getPath());
                merged.setDirection(StringUtils.hasText(base.getDirection()) ? base.getDirection() : item.getDirection());
                merged.setPlatformCode(base.getPlatformCode());
            } else {
                merged.setName(StringUtils.hasText(item.getName()) ? item.getName() : base.getName());
                merged.setPath(StringUtils.hasText(item.getPath()) ? item.getPath() : base.getPath());
                merged.setDirection(StringUtils.hasText(item.getDirection()) ? item.getDirection() : base.getDirection());
                merged.setPlatformCode(StringUtils.hasText(item.getPlatformCode()) ? item.getPlatformCode().trim() : null);
            }
            defaults.put(item.getKey(), merged);
        }
        return List.copyOf(defaults.values());
    }

    private boolean isPlaceholderPhoneLookup(WaterDtos.EndpointConfig item) {
        String path = item.getPath() == null ? "" : item.getPath().trim();
        boolean unbound = !StringUtils.hasText(item.getPlatformCode());
        return path.isEmpty() || "/account-by-phone".equals(path) || (unbound && "/meterInfo".equals(path));
    }

    private void ensureEnabled(WaterIntegrationConfig config, String apiKey) {
        if (!httpClient.endpointEnabled(config, apiKey)) {
            throw new ServiceException("接口已停用：" + apiKey);
        }
    }

    private boolean isMock(WaterIntegrationConfig config) {
        return config.getMode() != null && "MOCK".equalsIgnoreCase(config.getMode());
    }

    /**
     * 营收/客户查询软降级：MOCK、占位地址、或远端 ConnectException 时回落本地 mock，
     * 避免坐席页连环弹 customer api failed。
     */
    private <T> T softQuery(WaterIntegrationConfig config, String apiKey,
                            java.util.function.Supplier<T> mockCall,
                            java.util.function.Supplier<T> remoteCall) {
        if (isMock(config) || !httpClient.isRemoteReady(config, apiKey)) {
            return mockCall.get();
        }
        try {
            return remoteCall.get();
        } catch (Exception ex) {
            log.warn("客户侧查询失败，回落本地 mock: api={}, err={}",
                apiKey, ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
            return mockCall.get();
        }
    }

    private String first(String preferred, String fallback) {
        return StringUtils.hasText(preferred) ? preferred : fallback;
    }

    private String formatDate(Date date) {
        if (date == null) {
            return null;
        }
        return LocalDateTime.ofInstant(date.toInstant(), ZoneId.systemDefault()).format(TS);
    }

    private Date parseDate(String text, Date fallback) {
        if (!StringUtils.hasText(text)) {
            return fallback;
        }
        try {
            String normalized = text.contains("T") ? text.replace('T', ' ').substring(0, Math.min(19, text.length())) : text;
            LocalDateTime ldt = LocalDateTime.parse(normalized.length() >= 19 ? normalized.substring(0, 19) : normalized, TS);
            return Date.from(ldt.atZone(ZoneId.systemDefault()).toInstant());
        } catch (Exception e) {
            return fallback;
        }
    }

    private void appendAutoVisitEvent(Ticket ticket, String visitMode, String reason, String dispatchStatus) {
        TicketProcessEvent event = new TicketProcessEvent();
        event.setTicketId(ticket.getId());
        event.setTicketNo(ticket.getTicketNo());
        event.setEventType("VISIT");
        event.setTitle("\u56de\u8bbf\u5206\u6d41\uff08\u7b56\u7565\u81ea\u52a8\uff09");
        // 客户可见仅保留分流结论；判定细节（字段名/模型推理）只进 extraJson
        event.setContent("\u5bf9\u63a5\u72b6\u6001\u300c"
            + (StringUtils.hasText(dispatchStatus) ? dispatchStatus : "-")
            + "\u300d\u89e6\u53d1\u5efa\u8bae\uff1a" + WaterVisitSupport.modeLabel(visitMode));
        event.setExtraJson(JsonUtils.toJsonString(Map.of(
            "visitMode", visitMode,
            "auto", true,
            "reason", reason == null ? "" : reason,
            "dispatchStatus", dispatchStatus == null ? "" : dispatchStatus
        )));
        event.setOperatorId(0L);
        event.setOperatorName("\u7cfb\u7edf");
        ticketProcessEventMapper.insert(event);
    }
}
