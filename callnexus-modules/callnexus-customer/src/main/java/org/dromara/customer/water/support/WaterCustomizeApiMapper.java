package org.dromara.customer.water.support;

import org.dromara.customer.water.domain.WaterDispatchStatuses;
import org.dromara.customer.water.domain.dto.WaterDtos;
import org.springframework.util.StringUtils;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 管网二级热线工单：对齐《西宁智慧水务平台接口说明》customize-api。
 */
public final class WaterCustomizeApiMapper {

    public static final String CREATE_PATH = "/bpm/customize-api/{processId}/create-order/";
    public static final String LIST_PATH = "/bpm/customize-api/{processId}/list/";
    public static final String DETAIL_PATH = "/bpm/customize-api/{processId}/detail";
    public static final String HISTORY_PATH = "/bpm/customize-api/instance/history/{ticketNo}";
    public static final String TERMINATE_PATH = "/bpm/customize-api/{ticketNo}/end";

    private WaterCustomizeApiMapper() {
    }

    public static boolean isCustomizePath(String path) {
        return StringUtils.hasText(path) && path.toLowerCase(Locale.ROOT).contains("customize-api");
    }

    public static boolean isCustomizeAdapter(String adapter) {
        if (!StringUtils.hasText(adapter)) {
            return false;
        }
        String value = adapter.trim().toLowerCase(Locale.ROOT);
        return "customize".equals(value) || "customize-api".equals(value) || "bpm".equals(value);
    }

    /**
     * 仅当备注明确 adapter=unibpm 且已填流程编码时保留旧 UniBPM。
     */
    public static boolean keepUnibpm(String adapter, String processCode) {
        return "unibpm".equalsIgnoreCase(blank(adapter)) && StringUtils.hasText(processCode);
    }

    public static boolean useCustomizeApi(String path, String adapter, String processCode) {
        if (isCustomizeAdapter(adapter) || isCustomizePath(path)) {
            return true;
        }
        return !keepUnibpm(adapter, processCode);
    }

    public static String resolveProcessId(String path, String remarkProcessId) {
        if (StringUtils.hasText(remarkProcessId) && !isPlaceholder(remarkProcessId)) {
            return remarkProcessId.trim();
        }
        if (!StringUtils.hasText(path)) {
            return "";
        }
        String marker = "/customize-api/";
        int idx = path.toLowerCase(Locale.ROOT).indexOf(marker);
        if (idx < 0) {
            return "";
        }
        String rest = path.substring(idx + marker.length());
        if (rest.toLowerCase(Locale.ROOT).startsWith("instance/")) {
            return "";
        }
        int slash = rest.indexOf('/');
        String id = slash >= 0 ? rest.substring(0, slash) : rest;
        id = id.replace("{processId}", "")
            .replace("{id}", "")
            .replace("${id}", "")
            .replace(":id", "")
            .trim();
        return isPlaceholder(id) ? "" : id;
    }

    public static String applyProcessId(String path, String processId) {
        String out = StringUtils.hasText(path) ? path : CREATE_PATH;
        String id = blank(processId);
        return out.replace("{processId}", id)
            .replace("{id}", id)
            .replace("${id}", id)
            .replace(":id", id);
    }

    public static String applyTicketNo(String path, String ticketNo) {
        String encoded = encodePath(blank(ticketNo));
        String out = StringUtils.hasText(path) ? path : TERMINATE_PATH;
        return out.replace("{ticketNo}", encoded)
            .replace("{工单编号}", encoded)
            .replace("{businessKey}", encoded);
    }

    public static Map<String, Object> toCreateBody(WaterDtos.TicketPushRequest request,
                                                   String creatorId,
                                                   String creatorName) {
        Map<String, Object> form = WaterUnibpmTicketMapper.toStartBody(request, creatorId, creatorName);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("business_key", blank(request.getTicketNo()));
        body.put("_next_assignee", "");
        body.putAll(form);
        body.put("creator_id", firstNonBlank(creatorId, str(form.get("creator_id"))));
        body.put("creator_nm", firstNonBlank(creatorName, str(form.get("creator_nm")), "智能客服"));
        return body;
    }

    public static Map<String, Object> toTerminateBody(WaterDtos.TicketSecondaryOpRequest request) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("complete_nm", firstNonBlank(request.getOperatorName(), "智能客服"));
        body.put("complete_id", firstNonBlank(request.getOperatorId(), request.getOperatorName(), "0"));
        body.put("message", firstNonBlank(request.getContent(), "工单终止"));
        return body;
    }

    public static Map<String, Object> toDetailBody(String processInstanceId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", blank(processInstanceId));
        return body;
    }

    public static boolean accepted(Object parsed) {
        Map<String, Object> map = asMap(parsed);
        if (map == null) {
            return parsed != null;
        }
        Object code = first(map.get("Code"), map.get("code"), map.get("status"));
        if (code == null) {
            Object success = first(map.get("success"), map.get("Success"));
            if (success instanceof Boolean b) {
                return b;
            }
            return true;
        }
        String text = String.valueOf(code).trim();
        return "0".equals(text) || "200".equals(text) || "ok".equalsIgnoreCase(text) || "success".equalsIgnoreCase(text);
    }

    public static String messageOf(Object parsed, String fallback) {
        Map<String, Object> map = asMap(parsed);
        if (map == null) {
            return fallback;
        }
        Object msg = first(map.get("Message"), map.get("message"), map.get("msg"));
        return msg == null || !StringUtils.hasText(String.valueOf(msg)) ? fallback : String.valueOf(msg).trim();
    }

    public static Object payloadOf(Object parsed) {
        Map<String, Object> map = asMap(parsed);
        if (map == null) {
            return parsed;
        }
        Object response = first(map.get("Response"), map.get("response"), map.get("data"), map.get("Data"));
        return response == null ? parsed : response;
    }

    public static String extractExternalTicketNo(Object parsed, String fallbackTicketNo) {
        String found = findTicketNo(payloadOf(parsed));
        if (StringUtils.hasText(found)) {
            return found;
        }
        found = findTicketNo(parsed);
        return StringUtils.hasText(found) ? found : fallbackTicketNo;
    }

    public static WaterDtos.DispatchStatusView toStatusView(Object parsed, String ticketNo, String externalTicketNo) {
        WaterDtos.DispatchStatusView view = new WaterDtos.DispatchStatusView();
        view.setTicketNo(ticketNo);
        view.setExternalTicketNo(firstNonBlank(externalTicketNo, ticketNo));
        Object payload = payloadOf(parsed);
        Map<String, Object> map = firstMap(payload);
        if (map == null) {
            view.setStatus(WaterDispatchStatuses.PENDING_SIGN);
            return view;
        }
        String businessKey = firstText(map, "businessKey", "business_key", "ticketNo", "LSH");
        Map<String, Object> instance = asMap(map.get("processInstance"));
        if (!StringUtils.hasText(businessKey) && instance != null) {
            businessKey = firstText(instance, "businessKey", "business_key");
        }
        if (StringUtils.hasText(businessKey)) {
            view.setExternalTicketNo(businessKey);
        }
        Map<String, Object> data = asMap(first(map.get("data"), map.get("Data")));
        String taskName = firstText(map, "name", "taskName", "currentTask", "dispatchStatus");
        if (!StringUtils.hasText(taskName) && data != null) {
            taskName = firstText(data, "name", "taskName", "status", "dispatchStatus", "ResponseState");
        }
        String state = firstText(map, "state", "processState");
        if (!StringUtils.hasText(state) && instance != null) {
            state = firstText(instance, "state");
        }
        String status = mapDispatchStatus(taskName, state, data);
        view.setStatus(status);
        if (data != null) {
            view.setSignPerson(firstText(data, "signPerson", "signer"));
            view.setResponsiblePerson(firstText(data, "responsiblePerson", "handler"));
            view.setHandleResult(firstText(data, "handleResult", "result"));
        }
        if (WaterDispatchStatuses.TERMINATED.equals(status)) {
            view.setTerminated("是");
        }
        return view;
    }

    public static Map<String, Object> findListRow(Object parsed, String ticketNo, String externalTicketNo) {
        List<Map<String, Object>> rows = rowsOf(payloadOf(parsed));
        String wantTicket = blank(ticketNo);
        String wantExt = blank(externalTicketNo);
        for (Map<String, Object> row : rows) {
            String key = businessKeyOf(row);
            if (wantTicket.equals(key) || wantExt.equals(key)) {
                return row;
            }
        }
        return null;
    }

    public static String processInstanceIdOf(Map<String, Object> row) {
        if (row == null) {
            return "";
        }
        Map<String, Object> instance = asMap(row.get("processInstance"));
        if (instance != null) {
            String id = firstText(instance, "id");
            if (StringUtils.hasText(id)) {
                return id;
            }
        }
        return firstText(row, "processInstanceId");
    }

    private static String mapDispatchStatus(String taskName, String state, Map<String, Object> data) {
        String terminated = data == null ? "" : firstText(data, "terminated", "isTerminated");
        if ("是".equals(terminated) || containsAny(taskName, "终止") || containsAny(state, "TERMINAT")) {
            return WaterDispatchStatuses.TERMINATED;
        }
        String mapped = matchFlow(taskName);
        if (StringUtils.hasText(mapped)) {
            return mapped;
        }
        if ("COMPLETED".equalsIgnoreCase(blank(state))) {
            return WaterDispatchStatuses.CLOSED;
        }
        return WaterDispatchStatuses.PENDING_SIGN;
    }

    private static String matchFlow(String raw) {
        String text = blank(raw);
        if (!StringUtils.hasText(text)) {
            return "";
        }
        if (text.contains("办结") || text.contains("已完成")) {
            return WaterDispatchStatuses.CLOSED;
        }
        for (String step : WaterDispatchStatuses.FLOW_ORDER) {
            if (text.equals(step) || text.contains(step)) {
                return step;
            }
        }
        if (text.contains("签收") && !text.contains("待")) {
            return WaterDispatchStatuses.SIGNED;
        }
        return "";
    }

    private static String findTicketNo(Object payload) {
        Map<String, Object> map = firstMap(payload);
        if (map == null) {
            return "";
        }
        String direct = firstText(map, "businessKey", "business_key", "externalTicketNo", "ticketNo", "LSH");
        if (StringUtils.hasText(direct)) {
            return direct;
        }
        Map<String, Object> instance = asMap(map.get("processInstance"));
        if (instance != null) {
            return firstText(instance, "businessKey", "business_key");
        }
        return firstText(map, "id");
    }

    private static String businessKeyOf(Map<String, Object> row) {
        Map<String, Object> instance = asMap(row.get("processInstance"));
        if (instance != null) {
            String key = firstText(instance, "businessKey", "business_key");
            if (StringUtils.hasText(key)) {
                return key;
            }
        }
        return firstText(row, "businessKey", "business_key", "ticketNo");
    }

    private static List<Map<String, Object>> rowsOf(Object payload) {
        List<Map<String, Object>> rows = new ArrayList<>();
        if (payload instanceof List<?> list) {
            for (Object item : list) {
                Map<String, Object> map = asMap(item);
                if (map != null) {
                    rows.add(map);
                }
            }
            return rows;
        }
        Map<String, Object> map = asMap(payload);
        if (map == null) {
            return rows;
        }
        Object raw = first(map.get("rows"), map.get("Rows"), map.get("list"));
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                Map<String, Object> row = asMap(item);
                if (row != null) {
                    rows.add(row);
                }
            }
        }
        return rows;
    }

    private static Map<String, Object> firstMap(Object payload) {
        Map<String, Object> map = asMap(payload);
        if (map != null) {
            return map;
        }
        if (payload instanceof List<?> list && !list.isEmpty()) {
            return asMap(list.get(0));
        }
        return null;
    }

    private static Map<String, Object> asMap(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            map.forEach((k, v) -> {
                if (k != null) {
                    out.put(String.valueOf(k), v);
                }
            });
            return out;
        }
        return null;
    }

    private static String firstText(Map<String, Object> map, String... keys) {
        if (map == null || keys == null) {
            return "";
        }
        for (String key : keys) {
            Object value = map.get(key);
            if (value != null && StringUtils.hasText(String.valueOf(value))) {
                return String.valueOf(value).trim();
            }
        }
        return "";
    }

    private static Object first(Object... values) {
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

    private static boolean containsAny(String raw, String token) {
        return StringUtils.hasText(raw) && raw.toUpperCase(Locale.ROOT).contains(token.toUpperCase(Locale.ROOT));
    }

    private static boolean isPlaceholder(String value) {
        String text = blank(value);
        return text.isEmpty()
            || "{processId}".equals(text)
            || "{id}".equals(text)
            || "${id}".equals(text)
            || "YOUR_PROCESS_ID".equalsIgnoreCase(text)
            || "PROCESS_ID".equalsIgnoreCase(text);
    }

    private static String encodePath(String value) {
        return URLEncoder.encode(blank(value), StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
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
}
