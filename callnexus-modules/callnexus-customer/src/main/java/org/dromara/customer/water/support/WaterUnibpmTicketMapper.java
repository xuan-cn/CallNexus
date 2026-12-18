package org.dromara.customer.water.support;

import org.dromara.customer.water.domain.dto.WaterDtos;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Pipe-network secondary UniBPM start-process field mapping.
 * Body keys stay partner contract: LSH/JJCD/QY/WTLX/YWZT/LY/LXR/LXDH/DZ/...
 */
public final class WaterUnibpmTicketMapper {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static final Set<String> URGENCY = Set.of(
        "\u7d27\u6025", "\u52a0\u6025", "\u4e00\u822c", "\u975e\u5e38\u7d27\u6025");
    private static final Set<String> WORK_TYPES = Set.of(
        "\u4e1a\u52a1\u53cd\u9988", "\u7535\u8bdd\u8f6c\u63a5", "\u4e1a\u52a1\u6295\u8bc9", "\u4e1a\u52a1\u54a8\u8be2",
        "\u4e1a\u52a1\u62a5\u4fee", "\u4fe1\u606f\u53cd\u9988", "\u5176\u4ed6\u6295\u8bc9");
    private static final Set<String> TOPICS = Set.of(
        "\u8868\u4e95\u6545\u969c", "\u7ba1\u9053\u6545\u969c", "\u5176\u4ed6\u62a5\u4fee", "\u534f\u52a9\u505c\u6c34",
        "\u6c34\u8868\u8ba1\u91cf", "\u975e\u7ed9\u6c34\u4e95\u6545\u969c", "\u8868\u540e\u95ee\u9898",
        "\u4e95\u76d6\u4e95\u5ba4\u95ee\u9898", "IC\u5361\u8868\u6545\u969c", "\u7ed9\u6c34\u4e95\u6545\u969c",
        "\u6b20\u8d39\u505c\u6c34", "\u505c\u6c34\u4fe1\u606f", "\u6284\u8868\u6536\u8d39", "\u670d\u52a1\u6001\u5ea6",
        "\u6c34\u8d28\u95ee\u9898", "\u5176\u4ed6\u6295\u8bc9", "\u8def\u9762\u4fee\u590d", "\u957f\u671f\u6c34\u538b\u95ee\u9898",
        "\u65e0\u6c34\u3001\u6c34\u538b\u5c0f", "\u5de5\u7a0b\u8d28\u91cf", "\u6c34\u538b\u6062\u590d\u671f",
        "\u9600\u95e8\u6545\u969c", "\u4e95\u5ba4\u5192\u6c34", "\u7ba1\u7ebf\u786e\u8ba4", "\u7ba1\u7ebf\u6307\u4f4d",
        "\u6237\u8868\u95ee\u9898", "\u8def\u9762\u6062\u590d", "\u8fdb\u573a\u53cd\u9988",
        "\u5de5\u4f5c\u5185\u5bb9\u53cd\u9988", "\u5176\u4ed6\u53cd\u9988", "\u7a97\u53e3\u4e1a\u52a1\u54a8\u8be2",
        "\u4f9b\u6c34\u653f\u7b56\u6cd5\u89c4\u54a8\u8be2", "\u505c\u6c34\u4fe1\u606f\u54a8\u8be2", "\u53f7\u7801\u67e5\u8be2",
        "\u7f34\u8d39\u4fe1\u606f\u54a8\u8be2", "\u6c34\u8d28\u54a8\u8be2", "\u5176\u4ed6\u54a8\u8be2");
    private static final Set<String> AREAS = Set.of(
        "\u4e1c\u533a", "\u897f\u533a", "\u5317\u533a", "\u57ce\u5357\u65b0\u533a", "\u7ecf\u5f00\u533a",
        "\u6d77\u6e56\u65b0\u533a", "\u751f\u7269\u56ed\u533a", "\u88c5\u5907\u56ed\u533a", "\u5176\u4ed6",
        "\u4e2d\u533a", "\u591a\u5df4");

    private WaterUnibpmTicketMapper() {
    }

    public static boolean isUnibpmPath(String path) {
        if (!StringUtils.hasText(path)) {
            return false;
        }
        String p = path.toLowerCase(Locale.ROOT);
        return p.contains("unibpm") || (p.contains("/task/") && p.contains("start.json"));
    }

    public static Map<String, Object> toStartBody(WaterDtos.TicketPushRequest request,
                                                  String creatorId,
                                                  String creatorName) {
        // Partner: QY = EventAreaTxt (required dropdown)
        String qy = resolveAreaRequired(request.getDistrict(), request.getAddress());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("LSH", text(request.getTicketNo()));
        body.put("JJCD", mapUrgency(request.getUrgency()));
        body.put("QY", qy);
        // Partner sample wrongly reused WTLX for topic; docs use YWZT = EventTypeDetailTxt
        body.put("WTLX", mapWorkType(request.getBizCategory()));
        body.put("YWZT", mapTopic(request.getBizTopic(), request.getBizCategory()));
        body.put("LY", mapSource(request.getCallSource(), request.getCallSourceLabel()));
        body.put("LXR", firstNonBlank(request.getContactName(), "\u7528\u6237"));
        body.put("LXDH", firstNonBlank(request.getCallerNumber(), ""));
        body.put("DZ", firstNonBlank(request.getAddress(), request.getDistrict(), ""));
        body.put("creator_nm", firstNonBlank(creatorName, "\u667a\u80fd\u5ba2\u670d"));
        body.put("creator_id", firstNonBlank(creatorId, ""));
        body.put("WTMS", firstNonBlank(request.getIssueDescription(), request.getBizTopic(), "\u70ed\u7ebf\u4ea4\u529e"));
        String now = LocalDateTime.now().format(TS);
        body.put("LDSJ", firstNonBlank(request.getCallTime(), request.getPushedAt(), now));
        body.put("TJSJ", firstNonBlank(request.getPushedAt(), now));
        return body;
    }

    /**
     * Area QY must be partner dropdown values.
     * Refuse push when district missing and address cannot be recognized.
     */
    public static String resolveAreaRequired(String district, String address) {
        String mapped = mapArea(district, address);
        if (!StringUtils.hasText(blank(district)) && "\u5176\u4ed6".equals(mapped) && !StringUtils.hasText(blank(address))) {
            throw new IllegalArgumentException(
                "\u7f3a\u5c11\u533a\u57df(QY/EventAreaTxt)\uff0c\u63a8\u9001\u524d\u8bf7\u9009\u62e9\u7247\u533a");
        }
        if (!StringUtils.hasText(blank(district)) && "\u5176\u4ed6".equals(mapped)) {
            throw new IllegalArgumentException(
                "\u65e0\u6cd5\u8bc6\u522b\u533a\u57df(QY)\uff0c\u8bf7\u586b\u5199\u5bf9\u65b9\u8ba4\u53ef\u7684\u7247\u533a\uff08\u5982\u4e1c\u533a/\u897f\u533a/\u591a\u5df4\uff09");
        }
        return mapped;
    }

    public static String resolveProcessCode(String path, String remarkProcessCode) {
        if (StringUtils.hasText(remarkProcessCode)) {
            return remarkProcessCode.trim();
        }
        if (!StringUtils.hasText(path)) {
            return "";
        }
        int taskIdx = path.toLowerCase(Locale.ROOT).indexOf("/task/");
        if (taskIdx < 0) {
            return "";
        }
        String rest = path.substring(taskIdx + "/task/".length());
        int slash = rest.indexOf('/');
        String code = slash >= 0 ? rest.substring(0, slash) : rest;
        code = code.replace("{processCode}", "")
            .replace(":code", "")
            .replace("{code}", "")
            .trim();
        if (code.isEmpty() || "YOUR_PROCESS_CODE".equalsIgnoreCase(code) || "PROCESS_CODE".equalsIgnoreCase(code)) {
            return "";
        }
        return code;
    }

    public static String applyProcessCode(String path, String processCode) {
        if (!StringUtils.hasText(path)) {
            return path;
        }
        String code = StringUtils.hasText(processCode) ? processCode.trim() : "";
        String out = path;
        out = out.replace("{processCode}", code).replace("{code}", code).replace(":code", code);
        if (!StringUtils.hasText(code)) {
            return out;
        }
        if (out.toLowerCase(Locale.ROOT).contains("/task//")) {
            out = out.replace("/task//", "/task/" + code + "/");
        }
        return out;
    }

    public static String extractExternalTicketNo(Object parsed, String fallbackTicketNo) {
        if (parsed instanceof Map<?, ?> map) {
            Object direct = firstNonBlankObj(
                map.get("externalTicketNo"), map.get("ticketNo"), map.get("LSH"),
                map.get("lsh"), map.get("id"), map.get("taskId"), map.get("instanceId"),
                map.get("processInstanceId"), map.get("businessKey"));
            if (direct != null) {
                return String.valueOf(direct);
            }
            Object data = map.get("data");
            if (data instanceof Map<?, ?> dataMap) {
                Object nested = firstNonBlankObj(
                    dataMap.get("externalTicketNo"), dataMap.get("ticketNo"), dataMap.get("LSH"),
                    dataMap.get("lsh"), dataMap.get("id"), dataMap.get("taskId"),
                    dataMap.get("instanceId"), dataMap.get("processInstanceId"), dataMap.get("businessKey"));
                if (nested != null) {
                    return String.valueOf(nested);
                }
            }
            Object msg = map.get("msg");
            if (msg != null && String.valueOf(msg).contains("\u6210\u529f") && StringUtils.hasText(fallbackTicketNo)) {
                return fallbackTicketNo;
            }
        }
        return StringUtils.hasText(fallbackTicketNo) ? fallbackTicketNo : null;
    }

    public static boolean looksAccepted(Object parsed, int httpHintOk) {
        if (parsed instanceof Map<?, ?> map) {
            Object code = firstNonBlankObj(map.get("code"), map.get("status"), map.get("errcode"));
            if (code != null) {
                String c = String.valueOf(code).trim();
                if ("0".equals(c) || "200".equals(c) || "success".equalsIgnoreCase(c) || "ok".equalsIgnoreCase(c)) {
                    return true;
                }
                if ("1".equals(c) || "500".equals(c) || "fail".equalsIgnoreCase(c) || "error".equalsIgnoreCase(c)) {
                    return false;
                }
            }
            Object success = map.get("success");
            if (success instanceof Boolean b) {
                return b;
            }
            Object msg = map.get("msg");
            if (msg != null && String.valueOf(msg).contains("\u6210\u529f")) {
                return true;
            }
        }
        return httpHintOk >= 200 && httpHintOk < 300;
    }

    static String mapUrgency(String raw) {
        String text = blank(raw);
        if (URGENCY.contains(text)) {
            return text;
        }
        if (text.contains("\u975e\u5e38\u7d27\u6025") || text.contains("\u7279\u6025")) {
            return "\u975e\u5e38\u7d27\u6025";
        }
        if (text.contains("\u52a0\u6025")) {
            return "\u52a0\u6025";
        }
        if (text.contains("\u7d27\u6025") || text.contains("\u6025")) {
            return "\u7d27\u6025";
        }
        if (text.contains("\u666e\u901a") || text.contains("\u4e00\u822c") || text.isEmpty()) {
            return "\u4e00\u822c";
        }
        return "\u4e00\u822c";
    }

    static String mapArea(String district, String address) {
        String fromDistrict = mapAreaToken(blank(district));
        if (fromDistrict != null) {
            return fromDistrict;
        }
        String fromAddress = extractAreaFromAddress(blank(address));
        if (fromAddress != null) {
            return fromAddress;
        }
        return "\u5176\u4ed6";
    }

    /** @return partner dropdown value, or null if unrecognized */
    static String mapAreaToken(String text) {
        if (!StringUtils.hasText(text)) {
            return null;
        }
        if (AREAS.contains(text)) {
            return text;
        }
        // Explicit aliases (no duplicate case labels)
        if (eqAny(text, "\u57ce\u4e1c\u533a", "\u4e1c\u533a", "\u57ce\u4e1c")) {
            return "\u4e1c\u533a";
        }
        if (eqAny(text, "\u57ce\u897f\u533a", "\u897f\u533a", "\u57ce\u897f")) {
            return "\u897f\u533a";
        }
        if (eqAny(text, "\u57ce\u5317\u533a", "\u5317\u533a", "\u57ce\u5317")) {
            return "\u5317\u533a";
        }
        if (eqAny(text, "\u57ce\u4e2d\u533a", "\u4e2d\u533a", "\u57ce\u4e2d")) {
            return "\u4e2d\u533a";
        }
        if (eqAny(text, "\u57ce\u5357\u65b0\u533a", "\u5357\u533a", "\u57ce\u5357")) {
            return "\u57ce\u5357\u65b0\u533a";
        }
        if (eqAny(text, "\u7ecf\u6d4e\u6280\u672f\u5f00\u53d1\u533a", "\u7ecf\u5f00\u533a")) {
            return "\u7ecf\u5f00\u533a";
        }
        if (eqAny(text, "\u6d77\u6e56\u65b0\u533a", "\u6d77\u6e56")) {
            return "\u6d77\u6e56\u65b0\u533a";
        }
        if (eqAny(text, "\u751f\u7269\u56ed\u533a", "\u751f\u7269\u56ed")) {
            return "\u751f\u7269\u56ed\u533a";
        }
        if (eqAny(text, "\u88c5\u5907\u56ed\u533a", "\u88c5\u5907\u56ed")) {
            return "\u88c5\u5907\u56ed\u533a";
        }
        if (eqAny(text, "\u591a\u5df4", "\u591a\u5df4\u9547")) {
            return "\u591a\u5df4";
        }
        if (eqAny(text, "\u5176\u4ed6", "\u672a\u5206\u533a", "\u672a\u77e5")) {
            return "\u5176\u4ed6";
        }
        if (text.startsWith("\u57ce\u4e1c") || text.startsWith("\u4e1c\u533a")) {
            return "\u4e1c\u533a";
        }
        if (text.startsWith("\u57ce\u897f") || text.startsWith("\u897f\u533a")) {
            return "\u897f\u533a";
        }
        if (text.startsWith("\u57ce\u5317") || text.startsWith("\u5317\u533a")) {
            return "\u5317\u533a";
        }
        if (text.startsWith("\u57ce\u4e2d") || text.startsWith("\u4e2d\u533a")) {
            return "\u4e2d\u533a";
        }
        if (text.startsWith("\u57ce\u5357") || text.contains("\u57ce\u5357\u65b0\u533a")) {
            return "\u57ce\u5357\u65b0\u533a";
        }
        if (text.contains("\u591a\u5df4")) {
            return "\u591a\u5df4";
        }
        if (text.contains("\u6d77\u6e56")) {
            return "\u6d77\u6e56\u65b0\u533a";
        }
        if (text.contains("\u7ecf\u5f00") || text.contains("\u7ecf\u6d4e\u6280\u672f\u5f00\u53d1")) {
            return "\u7ecf\u5f00\u533a";
        }
        if (text.contains("\u751f\u7269\u56ed")) {
            return "\u751f\u7269\u56ed\u533a";
        }
        if (text.contains("\u88c5\u5907\u56ed")) {
            return "\u88c5\u5907\u56ed\u533a";
        }
        return null;
    }

    static String extractAreaFromAddress(String address) {
        if (!StringUtils.hasText(address)) {
            return null;
        }
        String[] needles = {
            "\u57ce\u5357\u65b0\u533a", "\u6d77\u6e56\u65b0\u533a", "\u751f\u7269\u56ed\u533a", "\u88c5\u5907\u56ed\u533a",
            "\u7ecf\u5f00\u533a", "\u7ecf\u6d4e\u6280\u672f\u5f00\u53d1\u533a",
            "\u57ce\u4e1c\u533a", "\u57ce\u897f\u533a", "\u57ce\u5317\u533a", "\u57ce\u4e2d\u533a",
            "\u591a\u5df4\u9547", "\u591a\u5df4",
            "\u4e1c\u533a", "\u897f\u533a", "\u5317\u533a", "\u4e2d\u533a"
        };
        for (String needle : needles) {
            if (address.contains(needle)) {
                return mapAreaToken(needle);
            }
        }
        return null;
    }

    static String mapWorkType(String bizCategory) {
        String text = blank(bizCategory);
        if (WORK_TYPES.contains(text)) {
            return text;
        }
        if (text.contains("\u62a5\u4fee")) {
            return "\u4e1a\u52a1\u62a5\u4fee";
        }
        if (text.contains("\u6295\u8bc9")) {
            return "\u4e1a\u52a1\u6295\u8bc9";
        }
        if (text.contains("\u54a8\u8be2")) {
            return "\u4e1a\u52a1\u54a8\u8be2";
        }
        if (text.contains("\u53cd\u9988")) {
            return "\u4e1a\u52a1\u53cd\u9988";
        }
        if (text.contains("\u8f6c\u63a5") || text.contains("\u8f6c\u529e")) {
            return "\u7535\u8bdd\u8f6c\u63a5";
        }
        return StringUtils.hasText(text) ? text : "\u4e1a\u52a1\u62a5\u4fee";
    }

    static String mapTopic(String bizTopic, String bizCategory) {
        String text = blank(bizTopic);
        if (TOPICS.contains(text)) {
            return text;
        }
        for (String topic : TOPICS) {
            if (text.contains(topic) || (topic.contains(text) && text.length() >= 2)) {
                return topic;
            }
        }
        String type = mapWorkType(bizCategory);
        return switch (type) {
            case "\u4e1a\u52a1\u62a5\u4fee" -> "\u5176\u4ed6\u62a5\u4fee";
            case "\u4e1a\u52a1\u6295\u8bc9" -> "\u5176\u4ed6\u6295\u8bc9";
            case "\u4e1a\u52a1\u54a8\u8be2" -> "\u5176\u4ed6\u54a8\u8be2";
            case "\u4fe1\u606f\u53cd\u9988", "\u4e1a\u52a1\u53cd\u9988" -> "\u5176\u4ed6\u53cd\u9988";
            default -> StringUtils.hasText(text) ? text : "\u5176\u4ed6\u62a5\u4fee";
        };
    }

    static String mapSource(String callSource, String callSourceLabel) {
        String label = blank(callSourceLabel);
        if (label.contains("\u5a92\u4f53")) {
            return "\u5a92\u4f53";
        }
        if (label.contains("12345") || label.contains("\u653f\u5e9c")) {
            return "\u5e02\u653f\u5e9c";
        }
        if (label.contains("\u7269\u4e1a")) {
            return "\u7269\u4e1a\u516c\u53f8";
        }
        if (label.contains("\u5185\u90e8") || label.contains("\u90e8\u95e8")) {
            return "\u5185\u90e8\u4eba\u5458";
        }
        if (label.contains("\u7528\u6237")) {
            return "\u7528\u6237";
        }
        String code = blank(callSource).toUpperCase(Locale.ROOT);
        return switch (code) {
            case "MEDIA" -> "\u5a92\u4f53";
            case "GOV_12345", "GOV" -> "\u5e02\u653f\u5e9c";
            case "DEPT", "INTERNAL" -> "\u5185\u90e8\u4eba\u5458";
            case "COMPANY" -> "\u516c\u53f8\u5185\u90e8";
            default -> "\u7528\u6237";
        };
    }

    private static boolean eqAny(String text, String... values) {
        for (String value : values) {
            if (text.equals(value)) {
                return true;
            }
        }
        return false;
    }

    private static String text(String value) {
        return value == null ? "" : value.trim();
    }

    private static String blank(String value) {
        return value == null ? "" : value.trim();
    }

    private static String firstNonBlank(String... values) {
        if (values == null) {
            return "";
        }
        for (String value : values) {
            if (StringUtils.hasText(value)) {
                return value.trim();
            }
        }
        return "";
    }

    private static Object firstNonBlankObj(Object... values) {
        if (values == null) {
            return null;
        }
        for (Object value : values) {
            if (value != null && StringUtils.hasText(String.valueOf(value))) {
                return value;
            }
        }
        return null;
    }
}
