package org.dromara.customer.water.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import lombok.RequiredArgsConstructor;
import org.dromara.ai.domain.AiAgent;
import org.dromara.ai.mapper.AiAgentMapper;
import org.dromara.common.core.domain.model.LoginUser;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.customer.form.domain.FormBusinessType;
import org.dromara.customer.form.domain.FormTemplate;
import org.dromara.customer.form.mapper.FormTemplateMapper;
import org.dromara.customer.ticket.domain.Ticket;
import org.dromara.customer.ticket.domain.TicketUrgencyLevel;
import org.dromara.customer.ticket.mapper.TicketUrgencyLevelMapper;
import org.dromara.customer.water.domain.WaterDispatchStatuses;
import org.dromara.customer.water.domain.WaterTicketDispatch;
import org.dromara.customer.water.domain.WaterVisitJudgeFields;
import org.dromara.customer.water.domain.WaterVisitPolicy;
import org.dromara.customer.water.domain.dto.WaterVisitPolicyDtos;
import org.dromara.customer.water.mapper.WaterTicketDispatchMapper;
import org.dromara.customer.water.mapper.WaterVisitPolicyMapper;
import org.dromara.customer.water.support.WaterVisitSupport;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 供水回访分流：智能体开关 + 客服动态条件（由大模型按二级「处理结果」对照条件判定）。
 * 示例条件 / 来源标签仍来自系统字典（见 {@link WaterVisitLexicon}）。
 */
@Service
@RequiredArgsConstructor
public class WaterVisitPolicyService {

    private static final List<String> DEFAULT_FORMAL_URGENCY = List.of("URGENT");

    private final WaterVisitPolicyMapper policyMapper;
    private final WaterTicketDispatchMapper dispatchMapper;
    private final WaterVisitLexicon lexicon;
    private final WaterVisitLlmJudgeService llmJudge;
    private final AiAgentMapper aiAgentMapper;
    private final TicketUrgencyLevelMapper urgencyLevelMapper;
    private final FormTemplateMapper formTemplateMapper;

    public WaterVisitPolicyDtos.PolicyView getPolicy() {
        return toView(requireOrCreate());
    }

    @Transactional(rollbackFor = Exception.class)
    public WaterVisitPolicyDtos.PolicyView savePolicy(WaterVisitPolicyDtos.PolicySaveRequest request) {
        if (request == null) {
            throw new ServiceException("缺少回访策略");
        }
        WaterVisitPolicy entity = requireOrCreate();
        boolean aiEnabled = Boolean.TRUE.equals(request.getAiEnabled());
        Long aiAgentId = request.getAiAgentId();
        if (aiEnabled) {
            aiAgentId = requireEnabledAgent(aiAgentId);
        } else {
            aiAgentId = aiAgentId == null ? null : requireEnabledAgent(aiAgentId);
        }
        entity.setAiEnabled(aiEnabled);
        entity.setAiAgentId(aiAgentId);
        String triggerStatus = resolveTriggerStatus(request.getTriggerStatus(), request.getTriggerStage());
        entity.setTriggerStatus(triggerStatus);
        entity.setTriggerStage(toLegacyStage(triggerStatus));
        List<String> judgeFields = resolveJudgeFields(request.getJudgeFields(), request.getJudgeField());
        entity.setJudgeFieldsJson(JsonUtils.toJsonString(judgeFields));
        entity.setJudgeField(judgeFields.get(0));
        entity.setSimpleDefaultCallback(Boolean.TRUE.equals(request.getSimpleDefaultCallback()));
        entity.setRequireVisitBeforeClose(Boolean.TRUE.equals(request.getRequireVisitBeforeClose()));
        List<String> formalUrgencyCodes = normalizeFormalUrgencyCodes(request.getFormalUrgencyCodes());
        if (aiEnabled && formalUrgencyCodes.isEmpty()) {
            throw new ServiceException("开启智能体回访时请至少选择一个正式单紧急程度");
        }
        entity.setFormalUrgencyCodesJson(JsonUtils.toJsonString(formalUrgencyCodes));
        entity.setIntakeTemplateId(resolveIntakeTemplateId(request.getIntakeTemplateId()));
        entity.setSimpleReconcileDays(normalizeSimpleReconcileDays(request.getSimpleReconcileDays()));
        // 回访分流页可不改条件；null 表示保持原条件池
        if (request.getConditions() != null) {
            List<WaterVisitPolicyDtos.ConditionItem> cleaned =
                mergeConditions(request.getConditions(), readConditions(entity.getConditionsJson()));
            entity.setConditionsJson(JsonUtils.toJsonString(cleaned));
        }
        policyMapper.updateById(entity);
        return toView(entity);
    }

    /** 分流条件页：只更新共用条件池（总开关仍由回访分流页控制） */
    @Transactional(rollbackFor = Exception.class)
    public WaterVisitPolicyDtos.PolicyView saveConditions(WaterVisitPolicyDtos.ConditionsSaveRequest request) {
        if (request == null) {
            throw new ServiceException("缺少分流条件");
        }
        WaterVisitPolicy entity = requireOrCreate();
        List<WaterVisitPolicyDtos.ConditionItem> cleaned =
            mergeConditions(request.getConditions(), readConditions(entity.getConditionsJson()));
        entity.setConditionsJson(JsonUtils.toJsonString(cleaned));
        policyMapper.updateById(entity);
        return toView(entity);
    }

    /** 建议 visitMode：AI | MANUAL */
    public String suggestVisitMode(Ticket ticket) {
        return WaterVisitSupport.normalizeChannel(decide(ticket).getChannel());
    }

    public WaterVisitPolicyDtos.DecisionView decide(Ticket ticket) {
        return decide(ticket, findDispatch(ticket));
    }

    public WaterVisitPolicyDtos.DecisionView decide(Ticket ticket, WaterTicketDispatch dispatch) {
        WaterVisitPolicy policy = requireOrCreate();
        WaterVisitPolicyDtos.DecisionView view = new WaterVisitPolicyDtos.DecisionView();
        if (!Boolean.TRUE.equals(policy.getAiEnabled())) {
            view.setChannel("MANUAL");
            view.setReason("\u667a\u80fd\u4f53\u56de\u8bbf\u672a\u5f00\u542f\uff0c\u5148\u7531\u4eba\u5de5\u5224\u65ad");
            return view;
        }
        if (WaterVisitSupport.isFormalTicket(ticket) && !allowsFormalAiVisit(ticket, policy)) {
            view.setChannel("MANUAL");
            view.setReason("\u5f53\u524d\u7d27\u6025\u7a0b\u5ea6\u672a\u7eb3\u5165\u667a\u80fd\u4f53\u56de\u8bbf\u8303\u56f4\uff0c\u8d70\u4eba\u5de5");
            return view;
        }
        if (policy.getAiAgentId() == null) {
            view.setChannel("MANUAL");
            view.setReason("\u672a\u9009\u62e9\u5206\u6d41\u5224\u5b9a\u7528\u667a\u80fd\u4f53\uff0c\u5148\u4eba\u5de5");
            return view;
        }
        List<WaterVisitPolicyDtos.ConditionItem> conditions = readConditions(policy.getConditionsJson());
        if (conditions.isEmpty()) {
            view.setChannel("MANUAL");
            view.setReason("\u5ba2\u670d\u8fd8\u6ca1\u586b\u5199\u5224\u65ad\u6761\u4ef6\uff0c\u5148\u7531\u4eba\u5de5\u5224\u65ad");
            return view;
        }
        WaterTicketDispatch effective = dispatch != null ? dispatch : findDispatch(ticket);
        if (effective == null && ticket != null
            && org.dromara.customer.ticket.support.TicketHandlePaths.isInternal(ticket.getHandlePath())) {
            effective = asJudgeDispatch(ticket);
        }
        return llmJudge.judge(ticket, effective, conditions, policy.getAiAgentId(), currentJudgeFields(policy));
    }

    /** 正式单紧急程度是否允许进入智能体回访 */
    public boolean allowsFormalAiVisit(Ticket ticket) {
        return allowsFormalAiVisit(ticket, requireOrCreate());
    }

    public List<String> currentJudgeFields() {
        return currentJudgeFields(requireOrCreate());
    }

    public boolean hasJudgeFieldValue(WaterTicketDispatch dispatch) {
        return WaterVisitJudgeFields.hasAllValues(dispatch, currentJudgeFields());
    }

    /** 内部工单：判定字段取自主单（处理结果等），不依赖二级派单表 */
    public boolean hasJudgeFieldValue(Ticket ticket) {
        return WaterVisitJudgeFields.hasAllValues(asJudgeDispatch(ticket), currentJudgeFields());
    }

    /** 将内部工单字段投影为判定用派单视图 */
    public WaterTicketDispatch asJudgeDispatch(Ticket ticket) {
        WaterTicketDispatch row = new WaterTicketDispatch();
        if (ticket == null) {
            return row;
        }
        row.setTicketId(ticket.getId());
        row.setTicketNo(ticket.getTicketNo());
        row.setDispatchStatus(blankTo(ticket.getCurrentNodeName(), ""));
        row.setHandleResult(ticket.getHandleResult());
        row.setHandleMeasure(ticket.getHandleMeasure());
        row.setEventCause(ticket.getEventCause());
        row.setUserOpinion(firstNonBlank(ticket.getCloseUserOpinion(), ticket.getAiCustomerOpinion()));
        row.setRemark(ticket.getCloseRemark());
        return row;
    }

    private static String blankTo(String value, String fallback) {
        return StringUtils.hasText(value) ? value.trim() : fallback;
    }

    private static String firstNonBlank(String a, String b) {
        if (StringUtils.hasText(a)) {
            return a.trim();
        }
        return StringUtils.hasText(b) ? b.trim() : null;
    }

    private List<String> currentJudgeFields(WaterVisitPolicy policy) {
        if (policy == null) {
            return WaterVisitJudgeFields.normalizeList(null);
        }
        return resolveJudgeFields(readJudgeFields(policy.getJudgeFieldsJson()), policy.getJudgeField());
    }

    private WaterTicketDispatch findDispatch(Ticket ticket) {
        if (ticket == null) {
            return null;
        }
        if (ticket.getId() != null) {
            WaterTicketDispatch byId = dispatchMapper.selectOne(Wrappers.<WaterTicketDispatch>lambdaQuery()
                .eq(WaterTicketDispatch::getTicketId, ticket.getId())
                .orderByDesc(WaterTicketDispatch::getId)
                .last("LIMIT 1"));
            if (byId != null) {
                return byId;
            }
        }
        if (!StringUtils.hasText(ticket.getTicketNo())) {
            return null;
        }
        return dispatchMapper.selectOne(Wrappers.<WaterTicketDispatch>lambdaQuery()
            .eq(WaterTicketDispatch::getTicketNo, ticket.getTicketNo())
            .orderByDesc(WaterTicketDispatch::getId)
            .last("LIMIT 1"));
    }

    /** 二级状态是否已到达配置的分流触发节点（含之后） */
    public boolean isVisitTriggerReady(String dispatchStatus) {
        return WaterDispatchStatuses.isAtOrAfter(dispatchStatus, currentTriggerStatus());
    }

    public String currentTriggerStatus() {
        WaterVisitPolicy policy = requireOrCreate();
        return resolveTriggerStatus(policy.getTriggerStatus(), policy.getTriggerStage());
    }

    /** @deprecated 使用 {@link #isVisitTriggerReady(String)} */
    public boolean isTriggerOnReport() {
        return WaterDispatchStatuses.REPORTED.equals(currentTriggerStatus());
    }

    /** @deprecated 使用 {@link #isVisitTriggerReady(String)} */
    public boolean isTriggerOnResolved() {
        return WaterDispatchStatuses.CLOSED.equals(currentTriggerStatus());
    }

    public boolean simpleDefaultCallback() {
        return Boolean.TRUE.equals(requireOrCreate().getSimpleDefaultCallback());
    }

    /** 简易纠偏自动办结窗口（天），默认 2，范围 1~30 */
    public int simpleReconcileDays() {
        return normalizeSimpleReconcileDays(requireOrCreate().getSimpleReconcileDays());
    }

    public boolean requireVisitBeforeClose() {
        return Boolean.TRUE.equals(requireOrCreate().getRequireVisitBeforeClose());
    }

    private WaterVisitPolicy requireOrCreate() {
        WaterVisitPolicy existing = policyMapper.selectOne(new LambdaQueryWrapper<WaterVisitPolicy>().last("LIMIT 1"));
        if (existing != null) {
            return existing;
        }
        WaterVisitPolicy created = new WaterVisitPolicy();
        created.setAiEnabled(true);
        created.setTriggerStatus(WaterDispatchStatuses.REPORTED);
        created.setTriggerStage("REPORT");
        created.setJudgeField(WaterVisitJudgeFields.DEFAULT);
        created.setJudgeFieldsJson(JsonUtils.toJsonString(List.of(WaterVisitJudgeFields.DEFAULT)));
        created.setSimpleDefaultCallback(false);
        created.setRequireVisitBeforeClose(false);
        created.setSimpleReconcileDays(2);
        created.setFormalUrgencyCodesJson(JsonUtils.toJsonString(DEFAULT_FORMAL_URGENCY));
        created.setConditionsJson(JsonUtils.toJsonString(defaultConditions()));
        policyMapper.insert(created);
        return created;
    }

    private int normalizeSimpleReconcileDays(Integer days) {
        if (days == null || days < 1) {
            return 2;
        }
        return Math.min(days, 30);
    }

    private WaterVisitPolicyDtos.PolicyView toView(WaterVisitPolicy entity) {
        WaterVisitPolicyDtos.PolicyView view = new WaterVisitPolicyDtos.PolicyView();
        view.setAiEnabled(Boolean.TRUE.equals(entity.getAiEnabled()));
        view.setAiAgentId(entity.getAiAgentId());
        view.setConditions(readConditions(entity.getConditionsJson()));
        String triggerStatus = resolveTriggerStatus(entity.getTriggerStatus(), entity.getTriggerStage());
        view.setTriggerStatus(triggerStatus);
        view.setTriggerStage(toLegacyStage(triggerStatus));
        view.setTriggerStatusOptions(List.copyOf(WaterDispatchStatuses.VISIT_TRIGGER_OPTIONS));
        List<String> judgeFields = currentJudgeFields(entity);
        view.setJudgeFields(judgeFields);
        view.setJudgeField(judgeFields.isEmpty() ? WaterVisitJudgeFields.DEFAULT : judgeFields.get(0));
        view.setJudgeFieldOptions(WaterVisitJudgeFields.options());
        view.setSimpleDefaultCallback(Boolean.TRUE.equals(entity.getSimpleDefaultCallback()));
        view.setRequireVisitBeforeClose(Boolean.TRUE.equals(entity.getRequireVisitBeforeClose()));
        List<Map<String, String>> urgencyOptions = formalUrgencyOptions();
        view.setFormalUrgencyOptions(urgencyOptions);
        view.setFormalUrgencyCodes(normalizeFormalUrgencyCodes(readFormalUrgencyCodes(entity.getFormalUrgencyCodesJson())));
        if (view.getFormalUrgencyCodes().isEmpty() && !urgencyOptions.isEmpty()) {
            view.setFormalUrgencyCodes(new ArrayList<>(DEFAULT_FORMAL_URGENCY));
        }
        view.setSampleConditions(lexicon.sampleConditionTexts());
        view.setIntakeTemplateId(entity.getIntakeTemplateId());
        view.setSimpleReconcileDays(normalizeSimpleReconcileDays(entity.getSimpleReconcileDays()));
        return view;
    }

    private Long resolveIntakeTemplateId(Long templateId) {
        if (templateId == null) {
            return null;
        }
        FormTemplate template = formTemplateMapper.selectById(templateId);
        if (template == null) {
            throw new ServiceException("来电受理工单模板不存在");
        }
        if (template.getBusinessType() != FormBusinessType.TICKET) {
            throw new ServiceException("来电受理只能选择工单模板");
        }
        if (!Boolean.TRUE.equals(template.getEnabled())) {
            throw new ServiceException("请选择已启用的工单模板");
        }
        return template.getId();
    }

    private boolean allowsFormalAiVisit(Ticket ticket, WaterVisitPolicy policy) {
        if (ticket == null || !WaterVisitSupport.isFormalTicket(ticket)) {
            return true;
        }
        List<String> allowed = normalizeFormalUrgencyCodes(readFormalUrgencyCodes(
            policy == null ? null : policy.getFormalUrgencyCodesJson()));
        if (allowed.isEmpty()) {
            allowed = new ArrayList<>(DEFAULT_FORMAL_URGENCY);
        }
        Set<String> codes = new LinkedHashSet<>(allowed);
        String code = ticket.getUrgencyCode() == null ? "" : ticket.getUrgencyCode().trim().toUpperCase(Locale.ROOT);
        if (StringUtils.hasText(code) && codes.contains(code)) {
            return true;
        }
        String name = ticket.getUrgencyName() == null ? "" : ticket.getUrgencyName().trim();
        if (!StringUtils.hasText(name)) {
            return false;
        }
        for (Map<String, String> opt : formalUrgencyOptions()) {
            if (codes.contains(opt.get("value")) && name.equals(opt.get("label"))) {
                return true;
            }
        }
        return false;
    }

    private List<String> normalizeFormalUrgencyCodes(List<String> raw) {
        Set<String> allowed = new LinkedHashSet<>();
        for (Map<String, String> opt : formalUrgencyOptions()) {
            if (opt.get("value") != null) {
                allowed.add(opt.get("value"));
            }
        }
        if (allowed.isEmpty()) {
            allowed.addAll(DEFAULT_FORMAL_URGENCY);
        }
        LinkedHashSet<String> next = new LinkedHashSet<>();
        if (raw != null) {
            for (String item : raw) {
                if (!StringUtils.hasText(item)) {
                    continue;
                }
                String code = item.trim().toUpperCase(Locale.ROOT);
                if (allowed.contains(code)) {
                    next.add(code);
                }
            }
        }
        return new ArrayList<>(next);
    }

    private List<String> readFormalUrgencyCodes(String json) {
        if (!StringUtils.hasText(json)) {
            return new ArrayList<>();
        }
        try {
            List<String> list = JsonUtils.parseObject(json, new TypeReference<>() {
            });
            return list == null ? new ArrayList<>() : list;
        } catch (Exception ignored) {
            return new ArrayList<>();
        }
    }

    private List<Map<String, String>> formalUrgencyOptions() {
        List<TicketUrgencyLevel> levels = urgencyLevelMapper.selectList(new LambdaQueryWrapper<TicketUrgencyLevel>()
            .eq(TicketUrgencyLevel::getEnabled, true)
            .orderByAsc(TicketUrgencyLevel::getSortOrder)
            .orderByDesc(TicketUrgencyLevel::getPriorityWeight));
        List<Map<String, String>> options = new ArrayList<>();
        if (levels == null || levels.isEmpty()) {
            Map<String, String> urgent = new LinkedHashMap<>();
            urgent.put("value", "URGENT");
            urgent.put("label", "\u7d27\u6025");
            urgent.put("color", "#E6A23C");
            options.add(urgent);
            Map<String, String> critical = new LinkedHashMap<>();
            critical.put("value", "CRITICAL");
            critical.put("label", "\u975e\u5e38\u7d27\u6025");
            critical.put("color", "#F56C6C");
            options.add(critical);
            return options;
        }
        for (TicketUrgencyLevel level : levels) {
            if (level == null || !StringUtils.hasText(level.getLevelCode())) {
                continue;
            }
            String code = level.getLevelCode().trim().toUpperCase(Locale.ROOT);
            String name = StringUtils.hasText(level.getLevelName()) ? level.getLevelName().trim() : code;
            // 正式单智能回访只暴露「紧急 / 非常紧急」类，普通/较急不参与
            boolean formalEligible = "URGENT".equals(code) || "CRITICAL".equals(code)
                || name.contains("\u975e\u5e38\u7d27\u6025") || "\u7d27\u6025".equals(name) || name.contains("\u7279\u6025");
            if (!formalEligible) {
                continue;
            }
            Map<String, String> row = new LinkedHashMap<>();
            row.put("value", code);
            row.put("label", name);
            row.put("color", StringUtils.hasText(level.getTagColor()) ? level.getTagColor() : "#909399");
            options.add(row);
        }
        if (options.isEmpty()) {
            Map<String, String> urgent = new LinkedHashMap<>();
            urgent.put("value", "URGENT");
            urgent.put("label", "\u7d27\u6025");
            urgent.put("color", "#E6A23C");
            options.add(urgent);
            Map<String, String> critical = new LinkedHashMap<>();
            critical.put("value", "CRITICAL");
            critical.put("label", "\u975e\u5e38\u7d27\u6025");
            critical.put("color", "#F56C6C");
            options.add(critical);
        }
        return options;
    }

    private List<String> resolveJudgeFields(List<String> judgeFields, String legacyField) {
        if (judgeFields != null && !judgeFields.isEmpty()) {
            return WaterVisitJudgeFields.normalizeList(judgeFields);
        }
        if (StringUtils.hasText(legacyField)) {
            return WaterVisitJudgeFields.normalizeList(List.of(legacyField));
        }
        return WaterVisitJudgeFields.normalizeList(null);
    }

    private List<String> readJudgeFields(String json) {
        if (!StringUtils.hasText(json)) {
            return new ArrayList<>();
        }
        try {
            List<String> list = JsonUtils.parseObject(json, new TypeReference<>() {
            });
            return list == null ? new ArrayList<>() : list;
        } catch (Exception ignored) {
            return new ArrayList<>();
        }
    }

    private Long requireEnabledAgent(Long aiAgentId) {
        if (aiAgentId == null) {
            throw new ServiceException("开启智能体回访时请选择判定用智能体");
        }
        String tenant = TenantHelper.getTenantId();
        AiAgent agent = aiAgentMapper.selectOne(Wrappers.<AiAgent>lambdaQuery()
            .eq(AiAgent::getTenantId, tenant)
            .eq(AiAgent::getId, aiAgentId)
            .eq(AiAgent::getEnabled, true)
            .last("LIMIT 1"));
        if (agent == null) {
            throw new ServiceException("所选智能体不存在或未启用");
        }
        if (agent.getChatModelId() == null) {
            throw new ServiceException("所选智能体未配置聊天模型");
        }
        return agent.getId();
    }

    private List<WaterVisitPolicyDtos.ConditionItem> mergeConditions(
        List<WaterVisitPolicyDtos.ConditionItem> incoming,
        List<WaterVisitPolicyDtos.ConditionItem> existing) {
        Map<String, WaterVisitPolicyDtos.ConditionItem> byId = new LinkedHashMap<>();
        Map<String, WaterVisitPolicyDtos.ConditionItem> byText = new LinkedHashMap<>();
        if (existing != null) {
            for (WaterVisitPolicyDtos.ConditionItem item : existing) {
                if (item == null || !StringUtils.hasText(item.getText())) {
                    continue;
                }
                if (StringUtils.hasText(item.getId())) {
                    byId.put(item.getId().trim(), item);
                }
                byText.putIfAbsent(item.getText().trim(), item);
            }
        }
        List<WaterVisitPolicyDtos.ConditionItem> list = new ArrayList<>();
        Set<String> seenText = new LinkedHashSet<>();
        String actorName = currentOperatorName();
        Long actorId = currentOperatorId();
        String now = OffsetDateTime.now(ZoneId.systemDefault()).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        if (incoming == null) {
            return list;
        }
        for (WaterVisitPolicyDtos.ConditionItem item : incoming) {
            if (item == null || !StringUtils.hasText(item.getText())) {
                continue;
            }
            String text = item.getText().trim();
            if (!seenText.add(text)) {
                continue;
            }
            WaterVisitPolicyDtos.ConditionItem prev = null;
            if (StringUtils.hasText(item.getId())) {
                prev = byId.get(item.getId().trim());
            }
            if (prev == null) {
                prev = byText.get(text);
            }
            WaterVisitPolicyDtos.ConditionItem row = new WaterVisitPolicyDtos.ConditionItem();
            row.setId(StringUtils.hasText(item.getId())
                ? item.getId().trim()
                : (prev != null && StringUtils.hasText(prev.getId()) ? prev.getId() : newConditionId()));
            row.setText(text);
            if (prev != null && StringUtils.hasText(prev.getCreatedByName())) {
                row.setCreatedBy(prev.getCreatedBy());
                row.setCreatedByName(prev.getCreatedByName());
                row.setCreatedAt(prev.getCreatedAt());
            } else if (StringUtils.hasText(item.getCreatedByName())) {
                row.setCreatedBy(item.getCreatedBy());
                row.setCreatedByName(item.getCreatedByName().trim());
                row.setCreatedAt(StringUtils.hasText(item.getCreatedAt()) ? item.getCreatedAt().trim() : now);
            } else {
                row.setCreatedBy(actorId);
                row.setCreatedByName(actorName);
                row.setCreatedAt(now);
            }
            list.add(row);
        }
        return list;
    }

    private List<WaterVisitPolicyDtos.ConditionItem> readConditions(String json) {
        if (!StringUtils.hasText(json)) {
            return new ArrayList<>();
        }
        try {
            List<WaterVisitPolicyDtos.ConditionItem> list = JsonUtils.parseObject(json, new TypeReference<>() {
            });
            return sanitizeConditions(list);
        } catch (Exception ignored) {
            return new ArrayList<>();
        }
    }

    private List<WaterVisitPolicyDtos.ConditionItem> sanitizeConditions(List<WaterVisitPolicyDtos.ConditionItem> raw) {
        List<WaterVisitPolicyDtos.ConditionItem> list = new ArrayList<>();
        if (raw == null) {
            return list;
        }
        Set<String> seen = new LinkedHashSet<>();
        for (WaterVisitPolicyDtos.ConditionItem item : raw) {
            if (item == null || !StringUtils.hasText(item.getText())) {
                continue;
            }
            String text = item.getText().trim();
            if (!seen.add(text)) {
                continue;
            }
            WaterVisitPolicyDtos.ConditionItem row = new WaterVisitPolicyDtos.ConditionItem();
            row.setId(StringUtils.hasText(item.getId()) ? item.getId().trim() : newConditionId());
            row.setText(text);
            row.setCreatedBy(item.getCreatedBy());
            row.setCreatedByName(StringUtils.hasText(item.getCreatedByName()) ? item.getCreatedByName().trim() : null);
            row.setCreatedAt(StringUtils.hasText(item.getCreatedAt()) ? item.getCreatedAt().trim() : null);
            list.add(row);
        }
        return list;
    }

    private List<WaterVisitPolicyDtos.ConditionItem> defaultConditions() {
        List<WaterVisitPolicyDtos.ConditionItem> list = new ArrayList<>();
        String now = OffsetDateTime.now(ZoneId.systemDefault()).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        for (WaterVisitLexicon.SampleCondition sample : lexicon.sampleConditions()) {
            WaterVisitPolicyDtos.ConditionItem item = new WaterVisitPolicyDtos.ConditionItem();
            item.setId(sample.id());
            item.setText(sample.text());
            item.setCreatedByName("系统");
            item.setCreatedAt(now);
            list.add(item);
        }
        return list;
    }

    private Long currentOperatorId() {
        try {
            return LoginHelper.isLogin() ? LoginHelper.getUserId() : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private String currentOperatorName() {
        try {
            LoginUser user = LoginHelper.getLoginUser();
            if (user != null && StringUtils.hasText(user.getNickname())) {
                return user.getNickname().trim();
            }
        } catch (Exception ignored) {
            // fall through
        }
        try {
            String username = LoginHelper.getUsername();
            if (StringUtils.hasText(username)) {
                return username.trim();
            }
        } catch (Exception ignored) {
            // fall through
        }
        return "系统";
    }

    private String newConditionId() {
        return "c" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    }

    private String resolveTriggerStatus(String triggerStatus, String legacyStage) {
        if (StringUtils.hasText(triggerStatus)) {
            return WaterDispatchStatuses.normalizeTrigger(triggerStatus);
        }
        return WaterDispatchStatuses.normalizeTrigger(legacyStage);
    }

    private String toLegacyStage(String triggerStatus) {
        return WaterDispatchStatuses.CLOSED.equals(WaterDispatchStatuses.normalizeTrigger(triggerStatus))
            ? "RESOLVED"
            : "REPORT";
    }
}
