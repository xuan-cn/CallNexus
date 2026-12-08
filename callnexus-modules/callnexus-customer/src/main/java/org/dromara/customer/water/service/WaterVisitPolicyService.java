package org.dromara.customer.water.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import lombok.RequiredArgsConstructor;
import org.dromara.ai.domain.AiAgent;
import org.dromara.ai.mapper.AiAgentMapper;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.customer.ticket.domain.Ticket;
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

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 供水回访分流：智能体开关 + 客服动态条件（由大模型按二级「处理结果」对照条件判定）。
 * 示例条件 / 来源标签仍来自系统字典（见 {@link WaterVisitLexicon}）。
 */
@Service
@RequiredArgsConstructor
public class WaterVisitPolicyService {

    private final WaterVisitPolicyMapper policyMapper;
    private final WaterTicketDispatchMapper dispatchMapper;
    private final WaterVisitLexicon lexicon;
    private final WaterVisitLlmJudgeService llmJudge;
    private final AiAgentMapper aiAgentMapper;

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
        List<WaterVisitPolicyDtos.ConditionItem> cleaned = normalizeConditions(request.getConditions());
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
        return llmJudge.judge(ticket, effective, conditions, policy.getAiAgentId(), currentJudgeFields(policy));
    }

    public List<String> currentJudgeFields() {
        return currentJudgeFields(requireOrCreate());
    }

    public boolean hasJudgeFieldValue(WaterTicketDispatch dispatch) {
        return WaterVisitJudgeFields.hasAllValues(dispatch, currentJudgeFields());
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
        created.setConditionsJson(JsonUtils.toJsonString(defaultConditions()));
        policyMapper.insert(created);
        return created;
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
        view.setSampleConditions(lexicon.sampleConditionTexts());
        return view;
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

    private List<WaterVisitPolicyDtos.ConditionItem> normalizeConditions(List<WaterVisitPolicyDtos.ConditionItem> raw) {
        List<WaterVisitPolicyDtos.ConditionItem> list = new ArrayList<>();
        if (raw == null) {
            return list;
        }
        for (WaterVisitPolicyDtos.ConditionItem item : raw) {
            if (item == null || !StringUtils.hasText(item.getText())) {
                continue;
            }
            WaterVisitPolicyDtos.ConditionItem row = new WaterVisitPolicyDtos.ConditionItem();
            row.setId(StringUtils.hasText(item.getId()) ? item.getId().trim() : newConditionId());
            row.setText(item.getText().trim());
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
            return normalizeConditions(list);
        } catch (Exception ignored) {
            return new ArrayList<>();
        }
    }

    private List<WaterVisitPolicyDtos.ConditionItem> defaultConditions() {
        List<WaterVisitPolicyDtos.ConditionItem> list = new ArrayList<>();
        for (WaterVisitLexicon.SampleCondition sample : lexicon.sampleConditions()) {
            WaterVisitPolicyDtos.ConditionItem item = new WaterVisitPolicyDtos.ConditionItem();
            item.setId(sample.id());
            item.setText(sample.text());
            list.add(item);
        }
        return list;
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
