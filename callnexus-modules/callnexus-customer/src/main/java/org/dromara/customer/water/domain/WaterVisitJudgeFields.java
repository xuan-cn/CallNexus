package org.dromara.customer.water.domain;

import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Formal visit judge source fields (multi-select). Labels use Unicode escapes to avoid source encoding issues.
 */
public final class WaterVisitJudgeFields {

    private WaterVisitJudgeFields() {
    }

    public static final String HANDLE_RESULT = "handleResult";
    public static final String HANDLE_MEASURE = "handleMeasure";
    public static final String EVENT_CAUSE = "eventCause";
    public static final String USER_OPINION = "userOpinion";
    public static final String REMARK = "remark";

    public static final String DEFAULT = HANDLE_RESULT;

    /** \u5904\u7406\u7ed3\u679c */
    private static final String LABEL_HANDLE_RESULT = "\u5904\u7406\u7ed3\u679c";
    /** \u5904\u7f6e\u63aa\u65bd */
    private static final String LABEL_HANDLE_MEASURE = "\u5904\u7f6e\u63aa\u65bd";
    /** \u4e8b\u4ef6\u539f\u56e0 */
    private static final String LABEL_EVENT_CAUSE = "\u4e8b\u4ef6\u539f\u56e0";
    /** \u7528\u6237\u610f\u89c1 */
    private static final String LABEL_USER_OPINION = "\u7528\u6237\u610f\u89c1";
    /** \u5907\u6ce8 */
    private static final String LABEL_REMARK = "\u5907\u6ce8";

    private static final Map<String, String> LABELS = new LinkedHashMap<>();
    private static final Map<String, Function<WaterTicketDispatch, String>> READERS = new LinkedHashMap<>();

    static {
        register(HANDLE_RESULT, LABEL_HANDLE_RESULT, WaterTicketDispatch::getHandleResult);
        register(HANDLE_MEASURE, LABEL_HANDLE_MEASURE, WaterTicketDispatch::getHandleMeasure);
        register(EVENT_CAUSE, LABEL_EVENT_CAUSE, WaterTicketDispatch::getEventCause);
        register(USER_OPINION, LABEL_USER_OPINION, WaterTicketDispatch::getUserOpinion);
        register(REMARK, LABEL_REMARK, WaterTicketDispatch::getRemark);
    }

    private static void register(String code, String label, Function<WaterTicketDispatch, String> reader) {
        LABELS.put(code, label);
        READERS.put(code, reader);
    }

    public static List<Map<String, String>> options() {
        List<Map<String, String>> list = new ArrayList<>();
        for (Map.Entry<String, String> entry : LABELS.entrySet()) {
            Map<String, String> row = new LinkedHashMap<>();
            row.put("value", entry.getKey());
            row.put("label", entry.getValue());
            list.add(row);
        }
        return list;
    }

    public static String normalize(String code) {
        if (!StringUtils.hasText(code)) {
            return DEFAULT;
        }
        String value = code.trim();
        if (READERS.containsKey(value)) {
            return value;
        }
        for (Map.Entry<String, String> entry : LABELS.entrySet()) {
            if (entry.getValue().equals(value) || entry.getKey().equalsIgnoreCase(value)) {
                return entry.getKey();
            }
        }
        return DEFAULT;
    }

    public static List<String> normalizeList(List<String> codes) {
        Set<String> set = new LinkedHashSet<>();
        if (codes != null) {
            for (String code : codes) {
                if (StringUtils.hasText(code)) {
                    set.add(normalize(code));
                }
            }
        }
        if (set.isEmpty()) {
            set.add(DEFAULT);
        }
        return new ArrayList<>(set);
    }

    public static String label(String code) {
        return LABELS.getOrDefault(normalize(code), LABELS.get(DEFAULT));
    }

    public static String labelsJoined(List<String> codes) {
        List<String> normalized = normalizeList(codes);
        List<String> labels = new ArrayList<>();
        for (String code : normalized) {
            labels.add(label(code));
        }
        return String.join("\u3001", labels);
    }

    public static String read(WaterTicketDispatch dispatch, String code) {
        if (dispatch == null) {
            return "";
        }
        Function<WaterTicketDispatch, String> reader = READERS.get(normalize(code));
        if (reader == null) {
            return "";
        }
        String value = reader.apply(dispatch);
        return value == null ? "" : value.trim();
    }

    public static List<Map<String, String>> readFacts(WaterTicketDispatch dispatch, List<String> codes) {
        List<Map<String, String>> facts = new ArrayList<>();
        for (String code : normalizeList(codes)) {
            Map<String, String> row = new LinkedHashMap<>();
            row.put("field", code);
            row.put("label", label(code));
            row.put("value", excerpt(read(dispatch, code), 800));
            facts.add(row);
        }
        return facts;
    }

    public static boolean hasAnyValue(WaterTicketDispatch dispatch, List<String> codes) {
        for (String code : normalizeList(codes)) {
            if (StringUtils.hasText(read(dispatch, code))) {
                return true;
            }
        }
        return false;
    }

    public static boolean hasAllValues(WaterTicketDispatch dispatch, List<String> codes) {
        for (String code : normalizeList(codes)) {
            if (!StringUtils.hasText(read(dispatch, code))) {
                return false;
            }
        }
        return true;
    }

    private static String excerpt(String value, int max) {
        if (value == null) {
            return "";
        }
        String text = value.trim();
        if (text.length() <= max) {
            return text;
        }
        return text.substring(0, max);
    }
}
