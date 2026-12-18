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
 * 管网二级「发起流程」字段映射（对齐第三方 SynOrder / UniBPM 文档）。
 * Body 字段名保持对方约定：LSH/JJCD/QY/WTLX/YWZT/LY/LXR/LXDH/DZ/...
 */
public final class WaterUnibpmTicketMapper {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static final Set<String> URGENCY = Set.of("紧急", "加急", "一般", "非常紧急");
    private static final Set<String> WORK_TYPES = Set.of(
        "业务反馈", "电话转接", "业务投诉", "业务咨询", "业务报修", "信息反馈", "其他投诉");
    private static final Set<String> TOPICS = Set.of(
        "表井故障", "管道故障", "其他报修", "协助停水", "水表计量", "非给水井故障", "表后问题",
        "井盖井室问题", "IC卡表故障", "给水井故障", "欠费停水", "停水信息", "抄表收费", "服务态度",
        "水质问题", "其他投诉", "路面修复", "长期水压问题", "无水、水压小", "工程质量", "水压恢复期",
        "阀门故障", "井室冒水", "管线确认", "管线指位", "户表问题", "路面恢复", "进场反馈",
        "工作内容反馈", "其他反馈", "窗口业务咨询", "供水政策法规咨询", "停水信息咨询", "号码查询",
        "缴费信息咨询", "水质咨询", "其他咨询");
    private static final Set<String> AREAS = Set.of(
        "东区", "西区", "北区", "城南新区", "经开区", "海湖新区", "生物园区", "装备园区", "其他", "中区", "多巴");

    private WaterUnibpmTicketMapper() {
    }

    public static boolean isUnibpmPath(String path) {
        if (!StringUtils.hasText(path)) {
            return false;
        }
        String p = path.toLowerCase(Locale.ROOT);
        return p.contains("unibpm") || p.contains("/task/") && p.contains("start.json");
    }

    public static Map<String, Object> toStartBody(WaterDtos.TicketPushRequest request,
                                                  String creatorId,
                                                  String creatorName) {
        Map<String, Object> body = new LinkedHashMap<>();
        // 对方 JS：QY=EventAreaTxt（区域最关键，必须是对方下拉值）
        String qy = resolveAreaRequired(request.getDistrict(), request.getAddress());
        body.put("LSH", text(request.getTicketNo()));
        body.put("JJCD", mapUrgency(request.getUrgency()));
        body.put("QY", qy);
        // 对方样例里主题误写成第二个 WTLX；文档字段为 YWZT=EventTypeDetailTxt
        body.put("WTLX", mapWorkType(request.getBizCategory()));
        body.put("YWZT", mapTopic(request.getBizTopic(), request.getBizCategory()));
        body.put("LY", mapSource(request.getCallSource(), request.getCallSourceLabel()));
        body.put("LXR", firstNonBlank(request.getContactName(), "用户"));
        body.put("LXDH", firstNonBlank(request.getCallerNumber(), ""));
        body.put("DZ", firstNonBlank(request.getAddress(), request.getDistrict(), ""));
        body.put("creator_nm", firstNonBlank(creatorName, "智能客服"));
        body.put("creator_id", firstNonBlank(creatorId, ""));
        body.put("WTMS", firstNonBlank(request.getIssueDescription(), request.getBizTopic(), "热线交办"));
        String now = LocalDateTime.now().format(TS);
        body.put("LDSJ", firstNonBlank(request.getCallTime(), request.getPushedAt(), now));
        body.put("TJSJ", firstNonBlank(request.getPushedAt(), now));
        return body;
    }

    /**
     * 区域 QY：只认对方下拉（东区/西区/北区/城南新区/经开区/海湖新区/生物园区/装备园区/其他/中区/多巴）。
     * 有片区却映射不出时抛错，避免把错误区域推给二级。
     */
    public static String resolveAreaRequired(String district, String address) {
        String mapped = mapArea(district, address);
        if (!StringUtils.hasText(blank(district)) && "其他".equals(mapped) && !StringUtils.hasText(blank(address))) {
            throw new IllegalArgumentException("缺少区域(QY/EventAreaTxt)，推送前请选择片区");
        }
        if (!StringUtils.hasText(blank(district)) && "其他".equals(mapped)) {
            // 仅有地址且猜不出片区：仍拒绝，避免二级按「其他」错误分流
            throw new IllegalArgumentException("无法识别区域(QY)，请填写对方认可的片区（如东区/西区/多巴）");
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
        // /hddev/api/unibpm/task/{code}/start.json 或 :code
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
        // 若 path 仍是 /task//start.json，插入 code
        if (out.toLowerCase(Locale.ROOT).contains("/task//")) {
            out = out.replace("/task//", "/task/" + code + "/");
        }
        return out;
    }

    /**
     * 从发起流程响应中尽量解析外部单号/流水。
     */
    public static String extractExternalTicketNo(Object parsed, String fallbackTicketNo) {
        if (parsed instanceof Map<?, ?> map) {
            Object direct = firstNonBlank(
                map.get("externalTicketNo"), map.get("ticketNo"), map.get("LSH"),
                map.get("lsh"), map.get("id"), map.get("taskId"), map.get("instanceId"),
                map.get("processInstanceId"), map.get("businessKey"));
            if (direct != null) {
                return String.valueOf(direct);
            }
            Object data = map.get("data");
            if (data instanceof Map<?, ?> dataMap) {
                Object nested = firstNonBlank(
                    dataMap.get("externalTicketNo"), dataMap.get("ticketNo"), dataMap.get("LSH"),
                    dataMap.get("lsh"), dataMap.get("id"), dataMap.get("taskId"),
                    dataMap.get("instanceId"), dataMap.get("processInstanceId"), dataMap.get("businessKey"));
                if (nested != null) {
                    return String.valueOf(nested);
                }
            }
            Object msg = map.get("msg");
            if (msg != null && String.valueOf(msg).contains("成功") && StringUtils.hasText(fallbackTicketNo)) {
                return fallbackTicketNo;
            }
        }
        return StringUtils.hasText(fallbackTicketNo) ? fallbackTicketNo : null;
    }

    public static boolean looksAccepted(Object parsed, int httpHintOk) {
        if (parsed instanceof Map<?, ?> map) {
            Object code = firstNonBlank(map.get("code"), map.get("status"), map.get("errcode"));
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
            if (msg != null && String.valueOf(msg).contains("成功")) {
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
        if (text.contains("非常紧急") || text.contains("特急")) {
            return "非常紧急";
        }
        if (text.contains("加急")) {
            return "加急";
        }
        if (text.contains("紧急") || text.contains("急")) {
            return "紧急";
        }
        if (text.contains("普通") || text.contains("一般") || text.isEmpty()) {
            return "一般";
        }
        return "一般";
    }

    static String mapArea(String district, String address) {
        // 优先片区字段（EventAreaTxt），地址只做已知片区名抽取，不用「含东/西」模糊猜
        String fromDistrict = mapAreaToken(blank(district));
        if (fromDistrict != null) {
            return fromDistrict;
        }
        String fromAddress = extractAreaFromAddress(blank(address));
        if (fromAddress != null) {
            return fromAddress;
        }
        return "其他";
    }

    /** @return 对方下拉值，无法识别返回 null */
    static String mapAreaToken(String text) {
        if (!StringUtils.hasText(text)) {
            return null;
        }
        if (AREAS.contains(text)) {
            return text;
        }
        return switch (text) {
            case "城东区", "东区", "城东" -> "东区";
            case "城西区", "西区", "城西" -> "西区";
            case "城北区", "北区", "城北" -> "北区";
            case "城中区", "中区", "城中" -> "中区";
            case "城南新区", "南区", "城南" -> "城南新区";
            case "经济技术开发区", "经开区" -> "经开区";
            case "海湖新区", "海湖" -> "海湖新区";
            case "生物园区", "生物园" -> "生物园区";
            case "装备园区", "装备园" -> "装备园区";
            case "多巴", "多巴镇" -> "多巴";
            case "其他", "未分区", "未知" -> "其他";
            default -> {
                // 复合文案如「城东区·朝阳」
                if (text.startsWith("城东") || text.startsWith("东区")) yield "东区";
                if (text.startsWith("城西") || text.startsWith("西区")) yield "西区";
                if (text.startsWith("城北") || text.startsWith("北区")) yield "北区";
                if (text.startsWith("城中") || text.startsWith("中区")) yield "中区";
                if (text.startsWith("城南") || text.contains("城南新区")) yield "城南新区";
                if (text.contains("多巴")) yield "多巴";
                if (text.contains("海湖")) yield "海湖新区";
                if (text.contains("经开") || text.contains("经济技术开发")) yield "经开区";
                if (text.contains("生物园")) yield "生物园区";
                if (text.contains("装备园")) yield "装备园区";
                yield null;
            }
        };
    }

    static String extractAreaFromAddress(String address) {
        if (!StringUtils.hasText(address)) {
            return null;
        }
        // 长词优先，避免「西宁市城东」误伤
        String[] needles = {
            "城南新区", "海湖新区", "生物园区", "装备园区", "经开区", "经济技术开发区",
            "城东区", "城西区", "城北区", "城中区", "多巴镇", "多巴",
            "东区", "西区", "北区", "中区"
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
        if (text.contains("报修")) {
            return "业务报修";
        }
        if (text.contains("投诉")) {
            return "业务投诉";
        }
        if (text.contains("咨询")) {
            return "业务咨询";
        }
        if (text.contains("反馈")) {
            return "业务反馈";
        }
        if (text.contains("转接") || text.contains("转办")) {
            return "电话转接";
        }
        return StringUtils.hasText(text) ? text : "业务报修";
    }

    static String mapTopic(String bizTopic, String bizCategory) {
        String text = blank(bizTopic);
        if (TOPICS.contains(text)) {
            return text;
        }
        for (String topic : TOPICS) {
            if (text.contains(topic) || topic.contains(text) && text.length() >= 2) {
                return topic;
            }
        }
        String type = mapWorkType(bizCategory);
        return switch (type) {
            case "业务报修" -> "其他报修";
            case "业务投诉" -> "其他投诉";
            case "业务咨询" -> "其他咨询";
            case "信息反馈", "业务反馈" -> "其他反馈";
            default -> StringUtils.hasText(text) ? text : "其他报修";
        };
    }

    static String mapSource(String callSource, String callSourceLabel) {
        String label = blank(callSourceLabel);
        if (label.contains("媒体")) {
            return "媒体";
        }
        if (label.contains("12345") || label.contains("政府")) {
            return "市政府";
        }
        if (label.contains("物业")) {
            return "物业公司";
        }
        if (label.contains("内部") || label.contains("部门")) {
            return "内部人员";
        }
        if (label.contains("用户")) {
            return "用户";
        }
        String code = blank(callSource).toUpperCase(Locale.ROOT);
        return switch (code) {
            case "MEDIA" -> "媒体";
            case "GOV_12345", "GOV" -> "市政府";
            case "DEPT", "INTERNAL" -> "内部人员";
            case "COMPANY" -> "公司内部";
            default -> "用户";
        };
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

    private static Object firstNonBlank(Object... values) {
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
