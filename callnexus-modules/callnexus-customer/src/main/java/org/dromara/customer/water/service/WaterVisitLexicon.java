package org.dromara.customer.water.service;

import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.dto.DictDataDTO;
import org.dromara.common.core.service.DictService;
import org.dromara.customer.ticket.domain.Ticket;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 供水回访分流词典：来电来源 / 匹配短语 / 人工提示词 / 示例条件。
 * 优先读系统字典，未配置时回退内置清单。
 */
@Component
@RequiredArgsConstructor
public class WaterVisitLexicon {

    public static final String DICT_CALL_SOURCE = "water_call_source";
    public static final String DICT_PHRASE = "water_visit_phrase";
    public static final String DICT_MANUAL_HINT = "water_visit_manual_hint";
    public static final String DICT_SAMPLE = "water_visit_sample_condition";

    private static final List<CallSourceDef> FALLBACK_SOURCES = List.of(
        new CallSourceDef("USER", "用户来电", List.of("用户来电")),
        new CallSourceDef("GOV_12345", "12345转办", List.of("12345", "12345转办")),
        new CallSourceDef("MEDIA", "媒体来电", List.of("媒体", "媒体来电")),
        new CallSourceDef("DEPT", "部门反馈", List.of("部门反馈", "部门"))
    );

    private static final List<PhraseDef> FALLBACK_PHRASES = List.of(
        phrase("非常紧急", "urgency", "非常紧急", "CRITICAL,EMERGENCY", null, null, null, null),
        phrase("特急", "urgency", "特急", null, null, null, null, null),
        phrase("紧急", "urgency", "紧急,非常紧急,特急", "URGENT,EMERGENCY,CRITICAL", null, null, null, null),
        phrase("12345转办", "callSource", null, "GOV_12345", "12345转办", null, null, null),
        phrase("媒体来电", "callSource", null, "MEDIA", "媒体来电", null, null, null),
        phrase("部门反馈", "callSource", null, "DEPT", "部门反馈", null, null, null),
        phrase("用户来电", "callSource", null, "USER", "用户来电", null, null, null),
        phrase("12345", "callSource", null, "GOV_12345", null, "12345", null, null),
        phrase("媒体", "callSource", null, "MEDIA", null, "媒体", null, null),
        phrase("投诉", "bizCategory", null, null, null, null, "业务投诉", "投诉"),
        phrase("报修", "bizCategory", null, null, null, null, "业务报修", null),
        phrase("咨询", "bizCategory", null, null, null, null, "业务咨询", null),
        phrase("手机号", "mobile", null, null, null, null, null, null)
    );

    private static final List<String> FALLBACK_MANUAL_HINTS = List.of(
        "先人工", "转人工", "人工处理", "人工判断", "人工回访",
        "不走", "不进入", "不能走", "不可以", "除外", "不包括", "不等于", "不是", "不含", "不包含", "不要"
    );

    private static final List<SampleCondition> FALLBACK_SAMPLES = List.of(
        new SampleCondition("c1", "非常紧急的先人工"),
        new SampleCondition("c2", "12345的单子先人工"),
        new SampleCondition("c3", "媒体来电先人工"),
        new SampleCondition("c4", "联系电话必须是手机号")
    );

    private final ObjectProvider<DictService> dictServiceProvider;

    public String callSourceLabel(String callSource) {
        String code = blank(callSource).toUpperCase(Locale.ROOT);
        for (CallSourceDef def : callSources()) {
            if (def.code().equalsIgnoreCase(code)) {
                return def.label();
            }
        }
        return FALLBACK_SOURCES.get(0).label();
    }

    public List<SampleCondition> sampleConditions() {
        List<SampleCondition> fromDict = loadSamples();
        return fromDict.isEmpty() ? FALLBACK_SAMPLES : fromDict;
    }

    public List<String> sampleConditionTexts() {
        return sampleConditions().stream().map(SampleCondition::text).toList();
    }

    public boolean containsManualHint(String text) {
        String raw = blank(text);
        if (raw.isEmpty()) {
            return false;
        }
        for (String hint : manualHints()) {
            if (raw.contains(hint)) {
                return true;
            }
        }
        return false;
    }

    public List<PhraseDef> phrases() {
        List<PhraseDef> fromDict = loadPhrases();
        List<PhraseDef> list = fromDict.isEmpty() ? new ArrayList<>(FALLBACK_PHRASES) : fromDict;
        list.sort(Comparator.comparingInt((PhraseDef p) -> p.phrase().length()).reversed());
        return list;
    }

    public MatchResult matchCondition(Ticket ticket, String rawText) {
        String text = blank(rawText);
        if (text.isEmpty()) {
            return new MatchResult(false, false);
        }
        String remaining = text;
        List<PhraseDef> hits = new ArrayList<>();
        for (PhraseDef rule : phrases()) {
            if (remaining.contains(rule.phrase())) {
                hits.add(rule);
                remaining = remaining.replace(rule.phrase(), " ");
            }
        }
        if (hits.isEmpty()) {
            return new MatchResult(false, false);
        }
        boolean anyMatch = hits.stream().anyMatch(rule -> matches(ticket, rule));
        boolean manualHint = containsManualHint(text);
        boolean pass = manualHint ? !anyMatch : anyMatch;
        return new MatchResult(true, pass);
    }

    private boolean matches(Ticket ticket, PhraseDef rule) {
        String field = blank(rule.field()).toLowerCase(Locale.ROOT);
        return switch (field) {
            case "mobile" -> isMobile(ticket.getCallerNumber());
            case "urgency" -> matchUrgency(ticket, rule);
            case "callsource" -> matchCallSource(ticket, rule);
            case "bizcategory" -> matchBiz(ticket, rule);
            default -> false;
        };
    }

    private boolean matchUrgency(Ticket ticket, PhraseDef rule) {
        String name = blank(ticket.getUrgencyName());
        String code = blank(ticket.getUrgencyCode());
        for (String n : rule.names()) {
            if (name.equals(n)) {
                return true;
            }
        }
        return containsAnyIgnore(code, rule.codes());
    }

    private boolean matchCallSource(Ticket ticket, PhraseDef rule) {
        String code = blank(ticket.getCallSource());
        String label = callSourceLabel(code);
        if (containsAnyIgnore(code, rule.codes())) {
            return true;
        }
        for (String l : rule.labels()) {
            if (label.equals(l)) {
                return true;
            }
        }
        for (String c : rule.contains()) {
            if (label.contains(c) || code.toUpperCase(Locale.ROOT).contains(c.toUpperCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private boolean matchBiz(Ticket ticket, PhraseDef rule) {
        String category = blank(ticket.getBizCategory());
        String topic = blank(ticket.getBizTopic());
        for (String c : rule.categories()) {
            if (category.equals(c)) {
                return true;
            }
        }
        for (String t : rule.topicContains()) {
            if (topic.contains(t)) {
                return true;
            }
        }
        return false;
    }

    private List<CallSourceDef> callSources() {
        List<CallSourceDef> fromDict = loadCallSources();
        return fromDict.isEmpty() ? FALLBACK_SOURCES : fromDict;
    }

    private List<String> manualHints() {
        List<String> fromDict = loadManualHints();
        return fromDict.isEmpty() ? FALLBACK_MANUAL_HINTS : fromDict;
    }

    private List<CallSourceDef> loadCallSources() {
        List<CallSourceDef> result = new ArrayList<>();
        for (DictDataDTO row : dictRows(DICT_CALL_SOURCE)) {
            if (!StringUtils.hasText(row.getDictValue()) || !StringUtils.hasText(row.getDictLabel())) {
                continue;
            }
            Map<String, String> meta = parseRemark(row.getRemark());
            result.add(new CallSourceDef(
                row.getDictValue().trim(),
                row.getDictLabel().trim(),
                splitCsv(meta.get("aliases"))
            ));
        }
        return result;
    }

    private List<PhraseDef> loadPhrases() {
        List<PhraseDef> result = new ArrayList<>();
        for (DictDataDTO row : dictRows(DICT_PHRASE)) {
            if (!StringUtils.hasText(row.getDictLabel())) {
                continue;
            }
            Map<String, String> meta = parseRemark(row.getRemark());
            result.add(new PhraseDef(
                row.getDictLabel().trim(),
                blank(meta.get("field")),
                splitCsv(meta.get("names")),
                splitCsv(meta.get("codes")),
                splitCsv(meta.get("labels")),
                splitCsv(meta.get("contains")),
                splitCsv(meta.get("categories")),
                splitCsv(meta.get("topicContains"))
            ));
        }
        return result;
    }

    private List<String> loadManualHints() {
        List<String> result = new ArrayList<>();
        for (DictDataDTO row : dictRows(DICT_MANUAL_HINT)) {
            if (StringUtils.hasText(row.getDictLabel())) {
                result.add(row.getDictLabel().trim());
            }
        }
        return result;
    }

    private List<SampleCondition> loadSamples() {
        List<SampleCondition> result = new ArrayList<>();
        for (DictDataDTO row : dictRows(DICT_SAMPLE)) {
            if (!StringUtils.hasText(row.getDictLabel())) {
                continue;
            }
            String id = StringUtils.hasText(row.getDictValue()) ? row.getDictValue().trim() : ("c" + (result.size() + 1));
            result.add(new SampleCondition(id, row.getDictLabel().trim()));
        }
        return result;
    }

    private List<DictDataDTO> dictRows(String dictType) {
        DictService dictService = dictServiceProvider.getIfAvailable();
        if (dictService == null) {
            return List.of();
        }
        try {
            List<DictDataDTO> rows = dictService.getDictData(dictType);
            return rows == null ? List.of() : rows;
        } catch (Exception ex) {
            return List.of();
        }
    }

    private static Map<String, String> parseRemark(String remark) {
        Map<String, String> map = new LinkedHashMap<>();
        if (!StringUtils.hasText(remark)) {
            return map;
        }
        // 支持 field=a|names=b 或 field=a;names=b（避免 SQL 备注里分号被脚本拆坏，推荐用 |）
        for (String part : remark.split("[|;]")) {
            String item = part.trim();
            int idx = item.indexOf('=');
            if (idx <= 0) {
                continue;
            }
            map.put(item.substring(0, idx).trim(), item.substring(idx + 1).trim());
        }
        return map;
    }

    private static List<String> splitCsv(String raw) {
        if (!StringUtils.hasText(raw)) {
            return List.of();
        }
        return Arrays.stream(raw.split(","))
            .map(String::trim)
            .filter(StringUtils::hasText)
            .collect(Collectors.toList());
    }

    private static boolean containsAnyIgnore(String raw, List<String> tokens) {
        String text = blank(raw).toUpperCase(Locale.ROOT);
        for (String token : tokens) {
            if (text.contains(token.toUpperCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isMobile(String phone) {
        if (!StringUtils.hasText(phone)) {
            return false;
        }
        return phone.replaceAll("[\\s-]", "").matches("^1\\d{10}$");
    }

    private static String blank(String value) {
        return value == null ? "" : value.trim();
    }

    private static PhraseDef phrase(String phrase, String field, String names, String codes,
                                    String labels, String contains, String categories, String topicContains) {
        return new PhraseDef(phrase, field, splitCsv(names), splitCsv(codes), splitCsv(labels),
            splitCsv(contains), splitCsv(categories), splitCsv(topicContains));
    }

    public record CallSourceDef(String code, String label, List<String> aliases) {
    }

    public record PhraseDef(String phrase, String field, List<String> names, List<String> codes,
                            List<String> labels, List<String> contains, List<String> categories,
                            List<String> topicContains) {
    }

    public record SampleCondition(String id, String text) {
    }

    public record MatchResult(boolean understood, boolean pass) {
    }
}
