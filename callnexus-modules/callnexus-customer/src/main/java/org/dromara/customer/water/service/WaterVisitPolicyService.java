package org.dromara.customer.water.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.customer.ticket.domain.Ticket;
import org.dromara.customer.water.domain.WaterVisitPolicy;
import org.dromara.customer.water.domain.dto.WaterVisitPolicyDtos;
import org.dromara.customer.water.mapper.WaterVisitPolicyMapper;
import org.dromara.customer.water.support.WaterVisitSupport;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 供水回访分流：智能体开关 + 客服动态条件。
 * 匹配词库 / 示例条件 / 人工提示词来自系统字典（见 {@link WaterVisitLexicon}）。
 */
@Service
@RequiredArgsConstructor
public class WaterVisitPolicyService {

    private final WaterVisitPolicyMapper policyMapper;
    private final WaterVisitLexicon lexicon;

    public WaterVisitPolicyDtos.PolicyView getPolicy() {
        return toView(requireOrCreate());
    }

    @Transactional(rollbackFor = Exception.class)
    public WaterVisitPolicyDtos.PolicyView savePolicy(WaterVisitPolicyDtos.PolicySaveRequest request) {
        if (request == null) {
            throw new ServiceException("缺少回访策略");
        }
        WaterVisitPolicy entity = requireOrCreate();
        entity.setAiEnabled(Boolean.TRUE.equals(request.getAiEnabled()));
        entity.setTriggerStage(normalizeStage(request.getTriggerStage()));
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
        WaterVisitPolicy policy = requireOrCreate();
        WaterVisitPolicyDtos.DecisionView view = new WaterVisitPolicyDtos.DecisionView();
        if (!Boolean.TRUE.equals(policy.getAiEnabled())) {
            view.setChannel("MANUAL");
            view.setReason("智能体回访未开启，先由人工判断");
            return view;
        }
        List<WaterVisitPolicyDtos.ConditionItem> conditions = readConditions(policy.getConditionsJson());
        if (conditions.isEmpty()) {
            view.setChannel("MANUAL");
            view.setReason("客服还没填写判断条件，先由人工判断");
            return view;
        }
        List<String> failed = new ArrayList<>();
        List<String> unknown = new ArrayList<>();
        for (WaterVisitPolicyDtos.ConditionItem item : conditions) {
            WaterVisitLexicon.MatchResult match = lexicon.matchCondition(ticket, item.getText());
            if (!match.understood()) {
                unknown.add(item.getText());
            } else if (!match.pass()) {
                failed.add(item.getText());
            }
        }
        if (!failed.isEmpty() || !unknown.isEmpty()) {
            List<String> parts = new ArrayList<>();
            if (!failed.isEmpty()) {
                parts.add("不符合：" + String.join("；", failed));
            }
            if (!unknown.isEmpty()) {
                parts.add("这句话还对不上工单字段，先人工：" + String.join("；", unknown));
            }
            view.setChannel("MANUAL");
            view.setReason(String.join("。", parts));
            return view;
        }
        view.setChannel("AI");
        view.setReason("符合客服填写的全部条件，直接智能体回访");
        return view;
    }

    public boolean isTriggerOnReport() {
        return "REPORT".equalsIgnoreCase(requireOrCreate().getTriggerStage());
    }

    public boolean isTriggerOnResolved() {
        return "RESOLVED".equalsIgnoreCase(requireOrCreate().getTriggerStage());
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
        created.setTriggerStage("REPORT");
        created.setSimpleDefaultCallback(false);
        created.setRequireVisitBeforeClose(false);
        created.setConditionsJson(JsonUtils.toJsonString(defaultConditions()));
        policyMapper.insert(created);
        return created;
    }

    private WaterVisitPolicyDtos.PolicyView toView(WaterVisitPolicy entity) {
        WaterVisitPolicyDtos.PolicyView view = new WaterVisitPolicyDtos.PolicyView();
        view.setAiEnabled(Boolean.TRUE.equals(entity.getAiEnabled()));
        view.setConditions(readConditions(entity.getConditionsJson()));
        view.setTriggerStage(normalizeStage(entity.getTriggerStage()));
        view.setSimpleDefaultCallback(Boolean.TRUE.equals(entity.getSimpleDefaultCallback()));
        view.setRequireVisitBeforeClose(Boolean.TRUE.equals(entity.getRequireVisitBeforeClose()));
        view.setSampleConditions(lexicon.sampleConditionTexts());
        return view;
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

    private String normalizeStage(String stage) {
        return "RESOLVED".equalsIgnoreCase(stage == null ? "" : stage.trim()) ? "RESOLVED" : "REPORT";
    }
}
