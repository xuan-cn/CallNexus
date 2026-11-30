package org.dromara.customer.water.client;

import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.customer.water.domain.WaterIntegrationConfig;
import org.dromara.customer.water.domain.dto.WaterDtos;
import org.dromara.customer.water.support.WaterDefaults;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Component
public class WaterHttpClient {

    public WaterDtos.AccountByPhoneResult accountByPhone(WaterIntegrationConfig config, String phone) {
        return get(config, "accountByPhone", Map.of("phone", phone), WaterDtos.AccountByPhoneResult.class);
    }

    public WaterDtos.AccountProfile accountProfile(WaterIntegrationConfig config, String accountNo) {
        return get(config, "accountProfile", Map.of("accountNo", accountNo), WaterDtos.AccountProfile.class);
    }

    public WaterDtos.BillingResult billing(WaterIntegrationConfig config, String accountNo, String channel) {
        return get(config, "billing", Map.of("accountNo", accountNo, "channel", channel == null ? "CALLCENTER" : channel),
            WaterDtos.BillingResult.class);
    }

    public WaterDtos.OutageResult outage(WaterIntegrationConfig config, String accountNo) {
        return get(config, "outage", Map.of("accountNo", accountNo), WaterDtos.OutageResult.class);
    }

    @SuppressWarnings("unchecked")
    public List<WaterDtos.DepartmentNode> departments(WaterIntegrationConfig config) {
        String body = getRaw(config, "departments", Map.of());
        Object parsed = JsonUtils.parseObject(body, Object.class);
        if (parsed instanceof List<?> list) {
            return list.stream()
                .map(item -> JsonUtils.parseObject(JsonUtils.toJsonString(item), WaterDtos.DepartmentNode.class))
                .collect(Collectors.toList());
        }
        // 兼容 { data: [] }
        if (parsed instanceof Map<?, ?> map && map.get("data") != null) {
            return JsonUtils.parseArray(JsonUtils.toJsonString(map.get("data")), WaterDtos.DepartmentNode.class);
        }
        throw new ServiceException("部门树响应格式无法解析");
    }

    public WaterDtos.DepartmentSuggestResult suggestDepartment(WaterIntegrationConfig config,
                                                               WaterDtos.DepartmentSuggestRequest request) {
        return post(config, "departmentSuggest", request, WaterDtos.DepartmentSuggestResult.class);
    }

    public WaterDtos.TicketPushResult ticketPush(WaterIntegrationConfig config, WaterDtos.TicketPushRequest request) {
        return post(config, "ticketPush", request, WaterDtos.TicketPushResult.class);
    }

    public WaterDtos.TicketSecondaryOpResult ticketSecondaryOp(WaterIntegrationConfig config,
                                                               String apiKey,
                                                               WaterDtos.TicketSecondaryOpRequest request) {
        return post(config, apiKey, request, WaterDtos.TicketSecondaryOpResult.class);
    }

    public WaterDtos.DispatchStatusView ticketStatus(WaterIntegrationConfig config, String ticketNo, String externalTicketNo) {
        Map<String, String> params = new java.util.LinkedHashMap<>();
        params.put("ticketNo", ticketNo);
        if (externalTicketNo != null && !externalTicketNo.isBlank()) {
            params.put("externalTicketNo", externalTicketNo);
        }
        return get(config, "ticketStatus", params, WaterDtos.DispatchStatusView.class);
    }

    private <T> T get(WaterIntegrationConfig config, String apiKey, Map<String, String> params, Class<T> type) {
        return JsonUtils.parseObject(getRaw(config, apiKey, params), type);
    }

    private String getRaw(WaterIntegrationConfig config, String apiKey, Map<String, String> params) {
        String url = buildUrl(config, apiKey, params);
        HttpRequest.Builder builder = HttpRequest.newBuilder()
            .uri(URI.create(url))
            .timeout(Duration.ofMillis(timeout(config)))
            .GET();
        applyAuth(builder, config);
        return send(builder.build(), config);
    }

    private <T> T post(WaterIntegrationConfig config, String apiKey, Object body, Class<T> type) {
        String url = buildUrl(config, apiKey, Map.of());
        HttpRequest.Builder builder = HttpRequest.newBuilder()
            .uri(URI.create(url))
            .timeout(Duration.ofMillis(timeout(config)))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(JsonUtils.toJsonString(body), StandardCharsets.UTF_8));
        applyAuth(builder, config);
        return JsonUtils.parseObject(send(builder.build(), config), type);
    }

    private String send(HttpRequest request, WaterIntegrationConfig config) {
        try {
            HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(timeout(config)))
                .version(HttpClient.Version.HTTP_1_1)
                .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                return unwrapData(response.body());
            }
            throw new ServiceException("客户接口 HTTP " + response.statusCode() + ": " + abbreviate(response.body()));
        } catch (ServiceException e) {
            throw e;
        } catch (Exception e) {
            throw new ServiceException("调用客户接口失败: " + e.getMessage());
        }
    }

    private String unwrapData(String body) {
        if (body == null || body.isBlank()) {
            return body;
        }
        try {
            Object parsed = JsonUtils.parseObject(body, Object.class);
            if (parsed instanceof Map<?, ?> map && map.containsKey("data") && (map.containsKey("code") || map.containsKey("success"))) {
                return JsonUtils.toJsonString(map.get("data"));
            }
        } catch (Exception ignored) {
            // raw body
        }
        return body;
    }

    private void applyAuth(HttpRequest.Builder builder, WaterIntegrationConfig config) {
        String secret = config.getAuthSecret();
        if (secret == null || secret.isBlank()) {
            return;
        }
        if ("BEARER".equalsIgnoreCase(config.getAuthType())) {
            builder.header("Authorization", "Bearer " + secret);
        } else if ("API_KEY".equalsIgnoreCase(config.getAuthType())) {
            builder.header("X-Api-Key", secret);
        }
    }

    private String buildUrl(WaterIntegrationConfig config, String apiKey, Map<String, String> params) {
        String path = pathOf(config, apiKey);
        String base = config.getBaseUrl() == null ? "" : config.getBaseUrl().replaceAll("/$", "");
        String full = base + (path.startsWith("/") ? path : "/" + path);
        if (params == null || params.isEmpty()) {
            return full;
        }
        String query = params.entrySet().stream()
            .filter(e -> e.getValue() != null)
            .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "="
                + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
            .collect(Collectors.joining("&"));
        return full + (full.contains("?") ? "&" : "?") + query;
    }

    private String pathOf(WaterIntegrationConfig config, String apiKey) {
        List<WaterDtos.EndpointConfig> endpoints = parseEndpoints(config.getEndpointsJson());
        return endpoints.stream()
            .filter(item -> apiKey.equals(item.getKey()))
            .map(WaterDtos.EndpointConfig::getPath)
            .findFirst()
            .orElseGet(() -> WaterDefaults.endpoints().stream()
                .filter(item -> apiKey.equals(item.getKey()))
                .map(WaterDtos.EndpointConfig::getPath)
                .findFirst()
                .orElse("/" + apiKey));
    }

    public List<WaterDtos.EndpointConfig> parseEndpoints(String json) {
        if (json == null || json.isBlank()) {
            return WaterDefaults.endpoints();
        }
        try {
            List<WaterDtos.EndpointConfig> parsed = JsonUtils.parseArray(json, WaterDtos.EndpointConfig.class);
            return parsed == null || parsed.isEmpty() ? WaterDefaults.endpoints() : parsed;
        } catch (Exception e) {
            return WaterDefaults.endpoints();
        }
    }

    public boolean endpointEnabled(WaterIntegrationConfig config, String apiKey) {
        return parseEndpoints(config.getEndpointsJson()).stream()
            .filter(item -> apiKey.equals(item.getKey()))
            .findFirst()
            .map(item -> item.getEnabled() == null || item.getEnabled())
            .orElse(true);
    }

    private int timeout(WaterIntegrationConfig config) {
        return config.getTimeoutMs() == null || config.getTimeoutMs() < 1000 ? 8000 : config.getTimeoutMs();
    }

    private String abbreviate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= 200 ? text : text.substring(0, 200) + "...";
    }
}
