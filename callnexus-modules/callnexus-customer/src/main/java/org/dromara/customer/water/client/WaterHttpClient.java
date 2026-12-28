package org.dromara.customer.water.client;

import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.customer.water.domain.WaterIntegrationConfig;
import org.dromara.customer.water.domain.dto.WaterDtos;
import org.dromara.customer.water.support.WaterCustomizeApiMapper;
import org.dromara.customer.water.support.WaterDefaults;
import org.dromara.customer.water.support.WaterUnibpmTicketMapper;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Component
public class WaterHttpClient {

    /** Default token TTL when login response has no expiresIn (30 minutes). */
    private static final long DEFAULT_TOKEN_TTL_MS = 30L * 60L * 1000L;
    /** Refresh skew so near-expiry tokens are treated as expired. */
    private static final long TOKEN_REFRESH_SKEW_MS = 60L * 1000L;

    private final ConcurrentHashMap<String, CachedToken> tokenCache = new ConcurrentHashMap<>();

    /** Drop cached PASSWORD_LOGIN tokens (e.g. after platform auth config changes). */
    public void clearTokenCache() {
        tokenCache.clear();
    }

    public WaterDtos.AccountByPhoneResult accountByPhone(WaterIntegrationConfig config, String phone) {
        return adaptAccountByPhone(getRaw(config, "accountByPhone", meterQueryParams(config, phone)), phone);
    }

    public WaterDtos.AccountProfile accountProfile(WaterIntegrationConfig config, String accountNo) {
        return adaptAccountProfile(getRaw(config, "accountProfile", Map.of("accountNo", accountNo)), accountNo);
    }

    public WaterDtos.BillingResult billing(WaterIntegrationConfig config, String accountNo, String channel) {
        Map<String, String> params = Map.of(
            "accountNo", accountNo,
            "channel", channel == null ? "CALLCENTER" : channel
        );
        WaterDtos.BillingResult result = adaptBilling(getRaw(config, "billing", params), accountNo);
        if (endpointEnabled(config, "pay") && hasBoundPath(config, "pay")) {
            try {
                List<WaterDtos.PaymentItem> payments = adaptPayments(getRaw(config, "pay", params));
                if (!payments.isEmpty()) {
                    result.setRecentPayments(payments);
                }
            } catch (Exception ignored) {
                // optional
            }
        }
        return result;
    }

    public WaterDtos.PayResult pay(WaterIntegrationConfig config, String accountNo) {
        Map<String, String> params = Map.of("accountNo", accountNo == null ? "" : accountNo);
        WaterDtos.PayResult result = new WaterDtos.PayResult();
        result.setAccountNo(accountNo);
        try {
            List<WaterDtos.PaymentItem> items = adaptPayments(getRaw(config, "pay", params));
            result.setItems(items);
            result.setResponseCode("\u6210\u529f");
            result.setMessage(items.isEmpty() ? "empty" : ("count=" + items.size()));
        } catch (Exception e) {
            result.setResponseCode("ERROR");
            result.setMessage(e.getMessage());
        }
        return result;
    }

    public WaterDtos.WaterUsageResult waterBill(WaterIntegrationConfig config, String accountNo) {
        Map<String, String> params = Map.of("accountNo", accountNo == null ? "" : accountNo);
        return adaptWaterUsage(getRaw(config, "waterBill", params), accountNo);
    }

    public Object rawJson(WaterIntegrationConfig config, String apiKey, Map<String, String> params) {
        return JsonUtils.parseObject(getRaw(config, apiKey, params == null ? Map.of() : params), Object.class);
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
        if (parsed instanceof Map<?, ?> map && map.get("data") != null) {
            return JsonUtils.parseArray(JsonUtils.toJsonString(map.get("data")), WaterDtos.DepartmentNode.class);
        }
        throw new ServiceException("department tree parse failed");
    }

    public WaterDtos.DepartmentSuggestResult suggestDepartment(WaterIntegrationConfig config,
                                                               WaterDtos.DepartmentSuggestRequest request) {
        return post(config, "departmentSuggest", request, WaterDtos.DepartmentSuggestResult.class);
    }

    public WaterDtos.TicketPushResult ticketPush(WaterIntegrationConfig config, WaterDtos.TicketPushRequest request) {
        WaterDtos.PlatformConfig platform = pipePlatform(config, "ticketPush");
        Map<String, Object> remarkMap = parseRemarkMap(platform == null ? null : platform.getRemark());
        return ticketPushCustomize(config, request, remarkMap);
    }

    /**
     * 管网二级：POST /bpm/customize-api/{processId}/create-order/
     */
    private WaterDtos.TicketPushResult ticketPushCustomize(WaterIntegrationConfig config,
                                                          WaterDtos.TicketPushRequest request,
                                                          Map<String, Object> remarkMap) {
        String processId = WaterCustomizeApiMapper.resolveProcessId(
            pathOf(config, "ticketPush"),
            firstRemark(remarkMap, "processId", "process_id", "processCode", "id"));
        if (!StringUtils.hasText(processId)) {
            throw new ServiceException("管网二级推送未配置流程ID processId（平台 PIPE 的 remark）");
        }
        String creatorId = firstRemark(remarkMap, "creatorId", "creator_id", "HTUserID");
        String creatorName = firstRemark(remarkMap, "creatorName", "creator_nm", "person");
        if (!StringUtils.hasText(creatorId)) {
            throw new ServiceException("管网二级推送未配置 creatorId（写在平台 PIPE 的 remark）");
        }
        if (!StringUtils.hasText(creatorName)) {
            creatorName = "智能客服";
        }
        Map<String, Object> body;
        try {
            body = WaterCustomizeApiMapper.toCreateBody(request, creatorId, creatorName);
        } catch (IllegalArgumentException ex) {
            throw new ServiceException(ex.getMessage());
        }
        String configured = pathOf(config, "ticketPush");
        String template = WaterCustomizeApiMapper.isCustomizePath(configured)
            ? configured : WaterCustomizeApiMapper.CREATE_PATH;
        String path = WaterCustomizeApiMapper.applyProcessId(template, processId);
        Object parsed = customizeExchange(config, "ticketPush", "POST", path, body);
        if (!WaterCustomizeApiMapper.accepted(parsed)) {
            throw new ServiceException("管网二级创建工单失败: " + WaterCustomizeApiMapper.messageOf(parsed, "创建失败"));
        }
        WaterDtos.TicketPushResult result = new WaterDtos.TicketPushResult();
        result.setAccepted(true);
        result.setExternalTicketNo(WaterCustomizeApiMapper.extractExternalTicketNo(parsed, request.getTicketNo()));
        result.setMessage(WaterCustomizeApiMapper.messageOf(parsed, "创建工单成功"));
        return result;
    }

    /**
     * 管网二级：POST /hddev/api/unibpm/task/:code/start.json
     * Header: Authorization Bearer + Uniwaterutoken；Body 为对方字段编码。
     */
    private WaterDtos.TicketPushResult ticketPushUnibpm(WaterIntegrationConfig config,
                                                       WaterDtos.TicketPushRequest request,
                                                       String path,
                                                       String remark) {
        Map<String, Object> remarkMap = parseRemarkMap(remark);
        String processCode = WaterUnibpmTicketMapper.resolveProcessCode(path,
            str(remarkMap.get("processCode")));
        if (!StringUtils.hasText(processCode)) {
            throw new ServiceException("管网二级推送未配置流程编码 processCode（平台 PIPE 的 remark 或接口 path）");
        }
        String creatorId = firstRemark(remarkMap, "creatorId", "creator_id", "HTUserID");
        String creatorName = firstRemark(remarkMap, "creatorName", "creator_nm", "person");
        if (!StringUtils.hasText(creatorId)) {
            throw new ServiceException("管网二级推送未配置 creatorId（统一平台用户 ID，写在平台 PIPE 的 remark）");
        }
        if (!StringUtils.hasText(creatorName)) {
            creatorName = "智能客服";
        }
        Map<String, Object> body;
        try {
            body = WaterUnibpmTicketMapper.toStartBody(request, creatorId, creatorName);
        } catch (IllegalArgumentException ex) {
            throw new ServiceException(ex.getMessage());
        }
        String resolvedPath = WaterUnibpmTicketMapper.applyProcessCode(path, processCode);
        ResolvedTarget target = resolveTarget(config, "ticketPush");
        String url = buildUrlWithPath(target, resolvedPath);
        String token = resolveBearerToken(target);
        HttpRequest.Builder builder = HttpRequest.newBuilder()
            .uri(URI.create(url))
            .timeout(Duration.ofMillis(target.timeoutMs()))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(JsonUtils.toJsonString(body), StandardCharsets.UTF_8));
        if (hasText(token)) {
            builder.header("Authorization", "Bearer " + token);
            String uniHeader = firstRemark(remarkMap, "uniwaterTokenHeader", "uniwaterHeader");
            if (!hasText(uniHeader)) {
                uniHeader = "Uniwaterutoken";
            }
            builder.header(uniHeader, token);
        }
        String raw;
        try {
            raw = sendRaw(builder.build(), target.timeoutMs());
        } catch (ServiceException ex) {
            if (!isUnauthorized(ex) || !canRefreshPasswordLogin(target)) {
                throw ex;
            }
            invalidateCachedToken(target);
            token = resolveBearerToken(target);
            HttpRequest.Builder retry = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofMillis(target.timeoutMs()))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JsonUtils.toJsonString(body), StandardCharsets.UTF_8));
            if (hasText(token)) {
                retry.header("Authorization", "Bearer " + token);
                retry.header("Uniwaterutoken", token);
            }
            raw = sendRaw(retry.build(), target.timeoutMs());
        }
        Object parsed = JsonUtils.parseObject(raw, Object.class);
        WaterDtos.TicketPushResult result = new WaterDtos.TicketPushResult();
        boolean ok = WaterUnibpmTicketMapper.looksAccepted(parsed, 200);
        result.setAccepted(ok);
        result.setExternalTicketNo(WaterUnibpmTicketMapper.extractExternalTicketNo(parsed, request.getTicketNo()));
        if (parsed instanceof Map<?, ?> map && map.get("msg") != null) {
            result.setMessage(String.valueOf(map.get("msg")));
        } else {
            result.setMessage(ok ? "发起流程成功" : abbreviate(raw));
        }
        if (!ok) {
            throw new ServiceException("管网二级发起流程失败: " + result.getMessage());
        }
        return result;
    }

    private String resolveBearerToken(ResolvedTarget target) {
        String type = target.authType() == null ? "NONE" : target.authType().trim().toUpperCase();
        if ("BEARER".equals(type) && hasText(target.authSecret())) {
            return target.authSecret();
        }
        if ("PASSWORD_LOGIN".equals(type)) {
            if (hasText(target.authSecret())) {
                return target.authSecret();
            }
            return obtainAccessToken(target);
        }
        if (hasText(target.authSecret())) {
            return target.authSecret();
        }
        return null;
    }

    private String buildUrlWithPath(ResolvedTarget target, String path) {
        if (path != null && (path.startsWith("http://") || path.startsWith("https://"))) {
            return path;
        }
        String base = target.baseUrl() == null ? "" : target.baseUrl().replaceAll("/$", "");
        if (!hasText(base)) {
            throw new ServiceException("管网二级平台未配置 baseUrl");
        }
        String p = path == null ? "" : path.trim();
        return base + (p.isEmpty() ? "" : (p.startsWith("/") ? p : "/" + p));
    }

    private WaterDtos.PlatformConfig platformOf(WaterIntegrationConfig config, String apiKey) {
        WaterDtos.EndpointConfig endpoint = parseEndpoints(config.getEndpointsJson()).stream()
            .filter(item -> apiKey.equals(item.getKey()))
            .findFirst()
            .orElse(null);
        String platformCode = endpoint == null ? null : endpoint.getPlatformCode();
        if (!hasText(platformCode)) {
            return null;
        }
        return parsePlatforms(config.getPlatformsJson()).stream()
            .filter(item -> platformCode.equals(item.getCode()))
            .findFirst()
            .orElse(null);
    }

    private boolean isUnibpmAdapter(String remark) {
        Map<String, Object> map = parseRemarkMap(remark);
        Object adapter = map.get("adapter");
        return adapter != null && "unibpm".equalsIgnoreCase(String.valueOf(adapter).trim());
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseRemarkMap(String remark) {
        if (!hasText(remark) || !remark.trim().startsWith("{")) {
            return Map.of();
        }
        try {
            Object parsed = JsonUtils.parseObject(remark, Object.class);
            if (parsed instanceof Map<?, ?> map) {
                Map<String, Object> out = new java.util.LinkedHashMap<>();
                map.forEach((k, v) -> {
                    if (k != null) {
                        out.put(String.valueOf(k), v);
                    }
                });
                return out;
            }
        } catch (Exception ignored) {
            // plain remark
        }
        return Map.of();
    }

    private String firstRemark(Map<String, Object> map, String... keys) {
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

    public WaterDtos.TicketSecondaryOpResult ticketSecondaryOp(WaterIntegrationConfig config,
                                                               String apiKey,
                                                               WaterDtos.TicketSecondaryOpRequest request) {
        if ("ticketTerminate".equals(apiKey)) {
            return ticketTerminateCustomize(config, request);
        }
        throw new ServiceException("管网二级仅提供创建、查询、终止接口，不支持" + apiKey);
    }

    private WaterDtos.TicketSecondaryOpResult ticketTerminateCustomize(WaterIntegrationConfig config,
                                                                      WaterDtos.TicketSecondaryOpRequest request) {
        String ticketNo = StringUtils.hasText(request.getTicketNo())
            ? request.getTicketNo() : request.getExternalTicketNo();
        String configured = pathOf(config, "ticketTerminate");
        String template = WaterCustomizeApiMapper.isCustomizePath(configured)
            ? configured : WaterCustomizeApiMapper.TERMINATE_PATH;
        String path = WaterCustomizeApiMapper.applyTicketNo(template, ticketNo);
        Object parsed = customizeExchange(config, "ticketTerminate", "POST", path,
            WaterCustomizeApiMapper.toTerminateBody(request));
        WaterDtos.TicketSecondaryOpResult result = new WaterDtos.TicketSecondaryOpResult();
        boolean ok = WaterCustomizeApiMapper.accepted(parsed);
        result.setAccepted(ok);
        result.setMessage(WaterCustomizeApiMapper.messageOf(parsed, ok ? "终止成功" : "终止失败"));
        if (!ok) {
            throw new ServiceException("管网二级终止失败: " + result.getMessage());
        }
        return result;
    }

    public WaterDtos.DispatchStatusView ticketStatus(WaterIntegrationConfig config, String ticketNo, String externalTicketNo) {
        WaterDtos.PlatformConfig platform = pipePlatform(config, "ticketStatus");
        Map<String, Object> remarkMap = parseRemarkMap(platform == null ? null : platform.getRemark());
        return ticketStatusCustomize(config, ticketNo, externalTicketNo, remarkMap);
    }

    private WaterDtos.DispatchStatusView ticketStatusCustomize(WaterIntegrationConfig config,
                                                              String ticketNo,
                                                              String externalTicketNo,
                                                              Map<String, Object> remarkMap) {
        String key = StringUtils.hasText(ticketNo) ? ticketNo : externalTicketNo;
        try {
            String configured = pathOf(config, "ticketStatus");
            String template = WaterCustomizeApiMapper.isCustomizePath(configured)
                ? configured : WaterCustomizeApiMapper.HISTORY_PATH;
            String historyPath = WaterCustomizeApiMapper.applyTicketNo(template, key);
            Object parsed = customizeExchange(config, "ticketStatus", "GET", historyPath, null);
            if (WaterCustomizeApiMapper.accepted(parsed)) {
                return WaterCustomizeApiMapper.toStatusView(parsed, ticketNo, key);
            }
        } catch (ServiceException ignored) {
            // 历史查询失败时再走列表/详情
        }
        String processId = WaterCustomizeApiMapper.resolveProcessId(
            pathOf(config, "ticketPush"),
            firstRemark(remarkMap, "processId", "process_id", "processCode", "id"));
        if (!StringUtils.hasText(processId)) {
            throw new ServiceException("管网二级状态查询失败，且未配置流程ID processId");
        }
        Object listParsed = customizeExchange(config, "ticketStatus", "POST",
            WaterCustomizeApiMapper.applyProcessId(WaterCustomizeApiMapper.LIST_PATH, processId),
            Map.of());
        Map<String, Object> row = WaterCustomizeApiMapper.findListRow(listParsed, ticketNo, externalTicketNo);
        if (row == null) {
            throw new ServiceException("管网二级未找到工单：" + key);
        }
        String instanceId = WaterCustomizeApiMapper.processInstanceIdOf(row);
        if (StringUtils.hasText(instanceId)) {
            Object detailParsed = customizeExchange(config, "ticketStatus", "POST",
                WaterCustomizeApiMapper.applyProcessId(WaterCustomizeApiMapper.DETAIL_PATH, processId),
                WaterCustomizeApiMapper.toDetailBody(instanceId));
            if (WaterCustomizeApiMapper.accepted(detailParsed)) {
                WaterDtos.DispatchStatusView view = WaterCustomizeApiMapper.toStatusView(detailParsed, ticketNo, key);
                if (!StringUtils.hasText(view.getStatus()) || "待签收".equals(view.getStatus())) {
                    WaterDtos.DispatchStatusView fromList = WaterCustomizeApiMapper.toStatusView(row, ticketNo, key);
                    if (StringUtils.hasText(fromList.getStatus())) {
                        view.setStatus(fromList.getStatus());
                    }
                }
                return view;
            }
        }
        return WaterCustomizeApiMapper.toStatusView(row, ticketNo, key);
    }

    private boolean useCustomizeApi(String path, Map<String, Object> remarkMap) {
        String adapter = firstRemark(remarkMap, "adapter");
        String processCode = firstRemark(remarkMap, "processCode", "processId", "process_id");
        return WaterCustomizeApiMapper.useCustomizeApi(path, adapter, processCode);
    }

    private Object customizeExchange(WaterIntegrationConfig config, String apiKey, String method, String path, Object body) {
        ResolvedTarget target = resolveTarget(config, apiKey);
        String url = buildUrlWithPath(target, path);
        HttpRequest.Builder builder = HttpRequest.newBuilder()
            .uri(URI.create(url))
            .timeout(Duration.ofMillis(target.timeoutMs()));
        if ("GET".equalsIgnoreCase(method) || body == null) {
            builder.GET();
        } else {
            builder.header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JsonUtils.toJsonString(body), StandardCharsets.UTF_8));
        }
        applyAuth(builder, target);
        String raw = sendCustomize(builder.build(), target.timeoutMs());
        return JsonUtils.parseObject(raw, Object.class);
    }

    private String sendCustomize(HttpRequest request, int timeoutMs) {
        try {
            HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(timeoutMs))
                .version(HttpClient.Version.HTTP_1_1)
                .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                return response.body() == null ? "" : response.body();
            }
            throw new ServiceException("HTTP " + response.statusCode() + ": " + abbreviate(response.body()));
        } catch (ServiceException e) {
            throw e;
        } catch (Exception e) {
            String detail = e.getMessage();
            if (detail == null || detail.isBlank()) {
                detail = e.getClass().getSimpleName();
            }
            throw new ServiceException("管网二级接口调用失败: " + detail);
        }
    }

    private WaterDtos.PlatformConfig pipePlatform(WaterIntegrationConfig config, String apiKey) {
        WaterDtos.PlatformConfig bound = platformOf(config, apiKey);
        if (bound != null) {
            return bound;
        }
        WaterDtos.PlatformConfig stored = parsePlatforms(config.getPlatformsJson()).stream()
            .filter(item -> "PIPE".equals(item.getCode()))
            .findFirst()
            .orElse(null);
        if (stored != null) {
            return stored;
        }
        return WaterDefaults.platforms().stream()
            .filter(item -> "PIPE".equals(item.getCode()))
            .findFirst()
            .orElse(null);
    }

    public WaterDtos.OutageResult outage(WaterIntegrationConfig config, String accountNo) {
        return get(config, "outage", Map.of("accountNo", accountNo), WaterDtos.OutageResult.class);
    }

    private <T> T get(WaterIntegrationConfig config, String apiKey, Map<String, String> params, Class<T> type) {
        return JsonUtils.parseObject(getRaw(config, apiKey, params), type);
    }

    private String getRaw(WaterIntegrationConfig config, String apiKey, Map<String, String> params) {
        return exchange(config, apiKey, params, null);
    }

    private <T> T post(WaterIntegrationConfig config, String apiKey, Object body, Class<T> type) {
        return JsonUtils.parseObject(exchange(config, apiKey, Map.of(), body), type);
    }

    /**
     * Authenticated exchange. For PASSWORD_LOGIN (without static authSecret):
     * on HTTP 401 clear token cache, re-login, and retry the business request once.
     */
    private String exchange(WaterIntegrationConfig config, String apiKey, Map<String, String> params, Object body) {
        ResolvedTarget target = resolveTarget(config, apiKey);
        try {
            return doExchange(config, apiKey, params, body, target);
        } catch (ServiceException ex) {
            if (!isUnauthorized(ex) || !canRefreshPasswordLogin(target)) {
                throw ex;
            }
            invalidateCachedToken(target);
            return doExchange(config, apiKey, params, body, target);
        }
    }

    private String doExchange(WaterIntegrationConfig config, String apiKey, Map<String, String> params,
                              Object body, ResolvedTarget target) {
        String url = buildUrl(target, apiKey, params == null ? Map.of() : params, config);
        HttpRequest.Builder builder = HttpRequest.newBuilder()
            .uri(URI.create(url))
            .timeout(Duration.ofMillis(target.timeoutMs()));
        if (body == null) {
            builder.GET();
        } else {
            builder.header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JsonUtils.toJsonString(body), StandardCharsets.UTF_8));
        }
        applyAuth(builder, target);
        return send(builder.build(), target.timeoutMs());
    }

    private String send(HttpRequest request, int timeoutMs) {
        try {
            HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(timeoutMs))
                .version(HttpClient.Version.HTTP_1_1)
                .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                return unwrapData(response.body());
            }
            throw new ServiceException("HTTP " + response.statusCode() + ": " + abbreviate(response.body()));
        } catch (ServiceException e) {
            throw e;
        } catch (Exception e) {
            String detail = e.getMessage();
            if (detail == null || detail.isBlank()) {
                detail = e.getClass().getSimpleName();
            }
            throw new ServiceException("customer api failed: " + detail);
        }
    }

    /**
     * Whether REAL mode can actually call remote for this endpoint
     * (has absolute baseUrl and not the placeholder example.com).
     */
    public boolean isRemoteReady(WaterIntegrationConfig config, String apiKey) {
        if (config == null || apiKey == null || apiKey.isBlank()) {
            return false;
        }
        ResolvedTarget target = resolveTarget(config, apiKey);
        String path = pathOf(config, apiKey);
        if (path != null && (path.startsWith("http://") || path.startsWith("https://"))) {
            return !path.contains("example.com");
        }
        String base = target.baseUrl() == null ? "" : target.baseUrl().trim();
        return !base.isEmpty() && !base.contains("example.com");
    }

    private boolean canRefreshPasswordLogin(ResolvedTarget target) {
        return isPasswordLogin(target) && !hasText(target.authSecret());
    }

    private boolean isPasswordLogin(ResolvedTarget target) {
        String type = target.authType() == null ? "NONE" : target.authType().trim().toUpperCase();
        return "PASSWORD_LOGIN".equals(type);
    }

    private boolean isUnauthorized(ServiceException ex) {
        String message = ex.getMessage();
        return message != null && message.startsWith("HTTP 401");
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
            // raw
        }
        return body;
    }

    private void applyAuth(HttpRequest.Builder builder, ResolvedTarget target) {
        String type = target.authType() == null ? "NONE" : target.authType().trim().toUpperCase();
        if ("BEARER".equals(type) && hasText(target.authSecret())) {
            builder.header("Authorization", "Bearer " + target.authSecret());
            return;
        }
        if ("API_KEY".equals(type) && hasText(target.authSecret())) {
            builder.header("X-Api-Key", target.authSecret());
            return;
        }
        if ("BASIC".equals(type) && hasText(target.username()) && hasText(target.password())) {
            String token = java.util.Base64.getEncoder()
                .encodeToString((target.username() + ":" + target.password()).getBytes(StandardCharsets.UTF_8));
            builder.header("Authorization", "Basic " + token);
            return;
        }
        if ("PASSWORD_LOGIN".equals(type)) {
            String bearer = target.authSecret();
            if (!hasText(bearer)) {
                bearer = obtainAccessToken(target);
            }
            if (hasText(bearer)) {
                builder.header("Authorization", "Bearer " + bearer);
            }
        }
    }

    private String tokenCacheKey(ResolvedTarget target) {
        // include password so credential rotation naturally misses the old entry
        return nvl(target.baseUrl()) + "|" + nvl(target.username()) + "|" + nvl(target.password())
            + "|" + nvl(target.tokenUrl());
    }

    private void invalidateCachedToken(ResolvedTarget target) {
        tokenCache.remove(tokenCacheKey(target));
    }

    private String obtainAccessToken(ResolvedTarget target) {
        String cacheKey = tokenCacheKey(target);
        CachedToken cached = tokenCache.get(cacheKey);
        if (cached != null && cached.usable()) {
            return cached.token();
        }
        if (cached != null) {
            tokenCache.remove(cacheKey, cached);
        }
        String tokenUrl = resolveTokenUrl(target);
        if (tokenUrl == null) {
            return null;
        }
        Map<String, String> body = new java.util.LinkedHashMap<>();
        body.put("username", hasText(target.username()) ? target.username() : "test");
        body.put("password", hasText(target.password()) ? target.password() : "test");
        try {
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(tokenUrl))
                .timeout(Duration.ofMillis(target.timeoutMs()))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JsonUtils.toJsonString(body), StandardCharsets.UTF_8))
                .build();
            // login response kept raw so top-level expiresIn is not lost by unwrapData
            String raw = sendRaw(request, target.timeoutMs());
            String token = extractToken(raw);
            if (!hasText(token)) {
                token = extractToken(unwrapData(raw));
            }
            if (hasText(token)) {
                long expireAt = System.currentTimeMillis() + resolveTokenTtlMs(raw) - TOKEN_REFRESH_SKEW_MS;
                if (expireAt <= System.currentTimeMillis()) {
                    expireAt = System.currentTimeMillis() + TOKEN_REFRESH_SKEW_MS;
                }
                tokenCache.put(cacheKey, new CachedToken(token, expireAt));
            }
            return token;
        } catch (ServiceException e) {
            throw e;
        } catch (Exception e) {
            throw new ServiceException("login failed: " + e.getMessage());
        }
    }

    private String sendRaw(HttpRequest request, int timeoutMs) {
        try {
            HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(timeoutMs))
                .version(HttpClient.Version.HTTP_1_1)
                .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                return response.body() == null ? "" : response.body();
            }
            throw new ServiceException("HTTP " + response.statusCode() + ": " + abbreviate(response.body()));
        } catch (ServiceException e) {
            throw e;
        } catch (Exception e) {
            throw new ServiceException("login failed: " + e.getMessage());
        }
    }

    private long resolveTokenTtlMs(String raw) {
        Long seconds = extractExpiresInSeconds(raw);
        if (seconds == null || seconds <= 0) {
            return DEFAULT_TOKEN_TTL_MS;
        }
        return seconds * 1000L;
    }

    private Long extractExpiresInSeconds(String raw) {
        if (!hasText(raw)) {
            return null;
        }
        try {
            Object parsed = JsonUtils.parseObject(raw, Object.class);
            if (!(parsed instanceof Map<?, ?> map)) {
                return null;
            }
            Object value = firstNonBlank(map.get("expiresIn"), map.get("expires_in"), map.get("expireIn"), map.get("expiration"));
            if (value == null && map.get("data") instanceof Map<?, ?> dataMap) {
                value = firstNonBlank(dataMap.get("expiresIn"), dataMap.get("expires_in"),
                    dataMap.get("expireIn"), dataMap.get("expiration"));
            }
            if (value == null) {
                return null;
            }
            long num = Long.parseLong(String.valueOf(value).trim());
            // treat large values as milliseconds
            if (num > 10_000_000L) {
                return Math.max(1L, num / 1000L);
            }
            return num;
        } catch (Exception ignored) {
            return null;
        }
    }

    private String resolveTokenUrl(ResolvedTarget target) {
        String path = target.tokenUrl();
        if (!hasText(path)) {
            path = "/login";
        }
        if (path.startsWith("http://") || path.startsWith("https://")) {
            return path;
        }
        String base = target.baseUrl() == null ? "" : target.baseUrl().replaceAll("/$", "");
        if (!hasText(base)) {
            return null;
        }
        return base + (path.startsWith("/") ? path : "/" + path);
    }

    private String extractToken(String raw) {
        if (!hasText(raw)) {
            return null;
        }
        try {
            Object parsed = JsonUtils.parseObject(raw, Object.class);
            if (parsed instanceof Map<?, ?> map) {
                Object token = firstNonBlank(map.get("accessToken"), map.get("token"), map.get("access_token"));
                if (token != null) {
                    return String.valueOf(token);
                }
                Object data = map.get("data");
                if (data instanceof Map<?, ?> dataMap) {
                    Object nested = firstNonBlank(dataMap.get("accessToken"), dataMap.get("token"), dataMap.get("access_token"));
                    if (nested != null) {
                        return String.valueOf(nested);
                    }
                }
            }
        } catch (Exception ignored) {
            return raw.trim();
        }
        return null;
    }

    private record CachedToken(String token, long expireAtEpochMs) {
        boolean usable() {
            return token != null && !token.isBlank() && System.currentTimeMillis() < expireAtEpochMs;
        }
    }

    private Object firstNonBlank(Object... values) {
        if (values == null) {
            return null;
        }
        for (Object value : values) {
            if (value != null && !String.valueOf(value).isBlank()) {
                return value;
            }
        }
        return null;
    }

    private String buildUrl(ResolvedTarget target, String apiKey, Map<String, String> params, WaterIntegrationConfig config) {
        String path = pathOf(config, apiKey);
        if (path != null && (path.startsWith("http://") || path.startsWith("https://"))) {
            return appendQuery(path, params);
        }
        String base = target.baseUrl() == null ? "" : target.baseUrl().replaceAll("/$", "");
        String full = base + (path == null || path.isBlank() ? "" : (path.startsWith("/") ? path : "/" + path));
        return appendQuery(full, params);
    }

    private String appendQuery(String full, Map<String, String> params) {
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

    private ResolvedTarget resolveTarget(WaterIntegrationConfig config, String apiKey) {
        WaterDtos.EndpointConfig endpoint = parseEndpoints(config.getEndpointsJson()).stream()
            .filter(item -> apiKey.equals(item.getKey()))
            .findFirst()
            .orElse(null);
        String boundCode = endpoint == null ? null : endpoint.getPlatformCode();
        if (!hasText(boundCode) && isPipeTicketApi(apiKey)) {
            boundCode = "PIPE";
        }
        final String platformCode = boundCode;
        if (hasText(platformCode)) {
            WaterDtos.PlatformConfig platform = parsePlatforms(config.getPlatformsJson()).stream()
                .filter(item -> platformCode.equals(item.getCode()))
                .findFirst()
                .orElse(null);
            if (platform != null) {
                int timeout = platform.getTimeoutMs() == null || platform.getTimeoutMs() < 1000
                    ? timeout(config) : platform.getTimeoutMs();
                return new ResolvedTarget(
                    platform.getBaseUrl(),
                    platform.getAuthType(),
                    platform.getAuthSecret(),
                    platform.getUsername(),
                    platform.getPassword(),
                    platform.getTokenUrl(),
                    timeout
                );
            }
        }
        return new ResolvedTarget(
            config.getBaseUrl(),
            config.getAuthType(),
            config.getAuthSecret(),
            null,
            null,
            null,
            timeout(config)
        );
    }

    private List<WaterDtos.PlatformConfig> parsePlatforms(String json) {
        if (json == null || json.isBlank()) {
            return WaterDefaults.platforms();
        }
        try {
            List<WaterDtos.PlatformConfig> parsed = JsonUtils.parseArray(json, WaterDtos.PlatformConfig.class);
            return parsed == null || parsed.isEmpty() ? WaterDefaults.platforms() : parsed;
        } catch (Exception e) {
            return WaterDefaults.platforms();
        }
    }

    private record ResolvedTarget(String baseUrl, String authType, String authSecret,
                                  String username, String password, String tokenUrl, int timeoutMs) {
    }

    private String pathOf(WaterIntegrationConfig config, String apiKey) {
        List<WaterDtos.EndpointConfig> endpoints = parseEndpoints(config.getEndpointsJson());
        String path = endpoints.stream()
            .filter(item -> apiKey.equals(item.getKey()))
            .map(WaterDtos.EndpointConfig::getPath)
            .findFirst()
            .orElseGet(() -> WaterDefaults.endpoints().stream()
                .filter(item -> apiKey.equals(item.getKey()))
                .map(WaterDtos.EndpointConfig::getPath)
                .findFirst()
                .orElse("/" + apiKey));
        if ("accountByPhone".equals(apiKey) && (!hasText(path) || "/account-by-phone".equals(path.trim()))) {
            return "/meterInfo";
        }
        return path;
    }

    /**
     * 营收「获取用户水表信息」：网关风格传 phone/MOBILE；
     * 原始 CSApi 路径再补 accessToken、queryJson、pagination。
     */
    private Map<String, String> meterQueryParams(WaterIntegrationConfig config, String phone) {
        String mobile = phone == null ? "" : phone.trim();
        Map<String, String> params = new LinkedHashMap<>();
        params.put("phone", mobile);
        params.put("MOBILE", mobile);
        String path = pathOf(config, "accountByPhone");
        if (isMeterCsApi(path)) {
            Map<String, String> queryJson = new LinkedHashMap<>();
            queryJson.put("MOBILE", mobile);
            Map<String, Object> pagination = new LinkedHashMap<>();
            pagination.put("rows", 100);
            pagination.put("page", 1);
            pagination.put("sidx", "");
            pagination.put("sord", "ASC");
            params.put("queryJson", JsonUtils.toJsonString(queryJson));
            params.put("pagination", JsonUtils.toJsonString(pagination));
            String token = resolveBearerToken(resolveTarget(config, "accountByPhone"));
            if (hasText(token)) {
                params.put("accessToken", token);
            }
        }
        return params;
    }

    private boolean isMeterCsApi(String path) {
        if (!hasText(path)) {
            return false;
        }
        String normalized = path.toLowerCase();
        return normalized.contains("getusermeterinfo") || normalized.contains("csapi");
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

    private boolean hasBoundPath(WaterIntegrationConfig config, String apiKey) {
        return parseEndpoints(config.getEndpointsJson()).stream()
            .filter(item -> apiKey.equals(item.getKey()))
            .findFirst()
            .map(item -> hasText(item.getPath()) && hasText(item.getPlatformCode()))
            .orElse(false);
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

    @SuppressWarnings("unchecked")
    private WaterDtos.AccountProfile adaptAccountProfile(String raw, String accountNo) {
        WaterDtos.AccountProfile direct = tryParse(raw, WaterDtos.AccountProfile.class);
        if (direct != null && hasText(direct.getAccountNo()) && hasText(direct.getAccountName())) {
            return direct;
        }
        Object parsed = JsonUtils.parseObject(raw, Object.class);
        WaterDtos.AccountProfile profile = new WaterDtos.AccountProfile();
        profile.setAccountNo(accountNo);
        if (parsed instanceof Map<?, ?> map) {
            Object consObj = map.get("C_CONS");
            if (consObj instanceof Map<?, ?> cons) {
                profile.setAccountNo(str(firstNonBlank(cons.get("CONS_NO"), accountNo)));
                profile.setAccountName(str(cons.get("CONS_NAME")));
                profile.setAddress(str(cons.get("WATER_ADDR")));
                profile.setRegion(str(firstNonBlank(cons.get("MR_SECT_NAME"), cons.get("ORG_NAME"))));
            }
            Object contactObj = map.get("C_CONTACT");
            if (contactObj instanceof List<?> list && !list.isEmpty() && list.get(0) instanceof Map<?, ?> contact) {
                profile.setReservedPhone(str(firstNonBlank(contact.get("MOBILE"), contact.get("HOMEPHONE"))));
            }
        }
        if (!hasText(profile.getAccountNo())) {
            profile.setAccountNo(accountNo);
        }
        return profile;
    }

    @SuppressWarnings("unchecked")
    private WaterDtos.BillingResult adaptBilling(String raw, String accountNo) {
        WaterDtos.BillingResult direct = tryParse(raw, WaterDtos.BillingResult.class);
        if (direct != null && hasText(direct.getAccountNo()) && direct.getResponseCode() != null) {
            return direct;
        }
        WaterDtos.BillingResult result = new WaterDtos.BillingResult();
        result.setAccountNo(accountNo);
        result.setResponseCode("OK");
        List<Map<String, Object>> rows = extractRows(JsonUtils.parseObject(raw, Object.class));
        if (!rows.isEmpty()) {
            Map<String, Object> first = rows.get(0);
            result.setAccountNo(str(firstNonBlank(first.get("CONS_NO"), accountNo)));
            result.setAccountName(str(first.get("CONS_NAME")));
            result.setAddress(str(first.get("ADDR")));
            result.setBalance(trimNumber(str(first.get("PREPAY_AMT"))));
            result.setBillingPeriod(str(first.get("YM")));
            double total = 0;
            int periods = 0;
            for (Map<String, Object> row : rows) {
                Double owe = toDouble(row.get("OWE_AMT"));
                if (owe != null && owe > 0) {
                    total += owe;
                    periods++;
                }
            }
            result.setArrearsPeriods(periods);
            result.setArrearsTotal(String.format("%.2f", total));
            result.setCurrentAmountDue(result.getArrearsTotal());
            if (periods == 0 && rows.size() == 1) {
                result.setResponseCode("EMPTY");
            }
        } else {
            result.setResponseCode("EMPTY");
            result.setArrearsTotal("0.00");
        }
        // keep Chinese status expected by service logs
        if ("OK".equals(result.getResponseCode())) {
            result.setResponseCode("\u6210\u529f");
        } else if ("EMPTY".equals(result.getResponseCode())) {
            result.setResponseCode("\u6682\u65e0\u8d26\u5355\u6570\u636e");
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private List<WaterDtos.PaymentItem> adaptPayments(String raw) {
        List<WaterDtos.PaymentItem> list = new ArrayList<>();
        List<Map<String, Object>> rows = extractRows(JsonUtils.parseObject(raw, Object.class));
        for (Map<String, Object> row : rows) {
            WaterDtos.PaymentItem item = new WaterDtos.PaymentItem();
            item.setPeriod(str(firstNonBlank(row.get("YM"), row.get("CHARGE_DATE"))));
            item.setAmount(trimNumber(str(firstNonBlank(row.get("RCV_AMT"), row.get("amount")))));
            item.setPaidAt(str(row.get("CHARGE_DATE")));
            item.setStatus(str(firstNonBlank(row.get("PAY_TYPE"), row.get("status"), "paid")));
            item.setPayMode(str(row.get("PAY_MODE")));
            item.setBalanceAfter(trimNumber(str(row.get("THIS_BAL"))));
            list.add(item);
            if (list.size() >= 20) {
                break;
            }
        }
        return list;
    }

    @SuppressWarnings("unchecked")
    private WaterDtos.WaterUsageResult adaptWaterUsage(String raw, String accountNo) {
        WaterDtos.WaterUsageResult result = new WaterDtos.WaterUsageResult();
        result.setAccountNo(accountNo);
        List<Map<String, Object>> rows = extractRows(JsonUtils.parseObject(raw, Object.class));
        for (Map<String, Object> row : rows) {
            WaterDtos.WaterUsageItem item = new WaterDtos.WaterUsageItem();
            item.setPeriod(str(row.get("YM")));
            item.setLastRead(trimNumber(str(row.get("LAST_MR_NUM"))));
            item.setThisRead(trimNumber(str(row.get("THIS_READ"))));
            item.setUsage(trimNumber(str(firstNonBlank(row.get("T_PQ"), row.get("ADD_PQ")))));
            item.setAmountDue(trimNumber(str(row.get("RCVBL_AMT"))));
            item.setSettleStatus(str(row.get("SETTLE_FLAG_STR")));
            item.setAccountName(str(row.get("CONS_NAME")));
            if (!hasText(result.getAccountNo())) {
                result.setAccountNo(str(firstNonBlank(row.get("CONS_NO"), accountNo)));
            }
            result.getItems().add(item);
            if (result.getItems().size() >= 24) {
                break;
            }
        }
        result.setResponseCode("\u6210\u529f");
        result.setMessage(result.getItems().isEmpty() ? "empty" : ("count=" + result.getItems().size()));
        return result;
    }

    @SuppressWarnings("unchecked")
    private WaterDtos.AccountByPhoneResult adaptAccountByPhone(String raw, String phone) {
        WaterDtos.AccountByPhoneResult result = new WaterDtos.AccountByPhoneResult();
        result.setPhone(phone);
        WaterDtos.AccountByPhoneResult direct = tryParse(raw, WaterDtos.AccountByPhoneResult.class);
        if (direct != null && hasText(direct.getAccountNo()) && (direct.getAccountNos() == null || direct.getAccountNos().isEmpty())) {
            if (!hasText(direct.getPhone())) {
                direct.setPhone(phone);
            }
            direct.setAccountNos(new ArrayList<>(List.of(direct.getAccountNo())));
            return direct;
        }
        Object parsed = JsonUtils.parseObject(raw, Object.class);
        Set<String> accountNos = new LinkedHashSet<>();
        if (parsed instanceof Map<?, ?> map) {
            Object cons = map.get("C_CONS");
            if (cons instanceof Map<?, ?> consMap) {
                addAccountNo(accountNos, consMap.get("CONS_NO"));
            }
            addAccountNo(accountNos, firstNonBlank(map.get("accountNo"), map.get("CONS_NO")));
            collectMeterAccountNos(accountNos, extractRows(parsed), phone);
        } else {
            collectMeterAccountNos(accountNos, extractRows(parsed), phone);
        }
        result.setAccountNos(new ArrayList<>(accountNos));
        if (!accountNos.isEmpty()) {
            result.setAccountNo(accountNos.iterator().next());
        }
        return result;
    }

    private void collectMeterAccountNos(Set<String> accountNos, List<Map<String, Object>> rows, String phone) {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        List<Map<String, Object>> matched = new ArrayList<>();
        String expect = digits(phone);
        for (Map<String, Object> row : rows) {
            String mobile = digits(str(firstNonBlank(row.get("MOBILE"), row.get("HOMEPHONE"), row.get("phone"))));
            if (!hasText(expect) || !hasText(mobile) || mobile.equals(expect) || mobile.endsWith(expect) || expect.endsWith(mobile)) {
                matched.add(row);
            }
        }
        List<Map<String, Object>> source = matched.isEmpty() ? rows : matched;
        for (Map<String, Object> row : source) {
            addAccountNo(accountNos, firstNonBlank(row.get("CONS_NO"), row.get("accountNo")));
        }
    }

    private void addAccountNo(Set<String> accountNos, Object value) {
        String accountNo = str(value);
        if (hasText(accountNo)) {
            accountNos.add(accountNo);
        }
    }

    private String digits(String value) {
        if (!hasText(value)) {
            return "";
        }
        return value.replaceAll("\\D+", "");
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> extractRows(Object parsed) {
        List<Map<String, Object>> rows = new ArrayList<>();
        if (parsed instanceof Map<?, ?> map) {
            Object rowsObj = map.get("rows");
            if (rowsObj instanceof List<?> list) {
                for (Object item : list) {
                    if (item instanceof Map<?, ?> row) {
                        rows.add((Map<String, Object>) row);
                    }
                }
            }
        } else if (parsed instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> row) {
                    rows.add((Map<String, Object>) row);
                }
            }
        }
        return rows;
    }

    private <T> T tryParse(String raw, Class<T> type) {
        try {
            return JsonUtils.parseObject(raw, type);
        } catch (Exception e) {
            return null;
        }
    }

    private boolean isPipeTicketApi(String apiKey) {
        return "ticketPush".equals(apiKey) || "ticketTerminate".equals(apiKey) || "ticketStatus".equals(apiKey);
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private String nvl(String value) {
        return value == null ? "" : value;
    }

    private String str(Object value) {
        return value == null ? null : String.valueOf(value).trim();
    }

    private String trimNumber(String value) {
        if (value == null) {
            return null;
        }
        return value.trim().replaceAll("\\s+", "");
    }

    private Double toDouble(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return Double.parseDouble(String.valueOf(value).trim().replaceAll("\\s+", ""));
        } catch (Exception e) {
            return null;
        }
    }
}
