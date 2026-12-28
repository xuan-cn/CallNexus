package org.dromara.customer.water.client;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.customer.water.domain.WaterIntegrationConfig;
import org.dromara.customer.water.domain.dto.WaterDtos;
import org.dromara.customer.water.mapper.WaterIntegrationConfigMapper;
import org.dromara.customer.water.support.WaterDefaults;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Weipigis affected-users iframe: backend exchanges OAuth token; frontend only gets iframe URL.
 * <p>
 * All hosts/paths/credentials come from water-integration config:
 * platform GIS (baseUrl, username, password, authSecret=appKey, tokenUrl, remark JSON),
 * endpoint affectedUsersGis (path=iframe path, platformCode=GIS).
 */
@Component
@RequiredArgsConstructor
public class WaterGisAffectedUsersClient {

    /** Lookup key for endpoint row in water-integration config (not a remote path). */
    public static final String ENDPOINT_KEY = "affectedUsersGis";
    /** Lookup key for platform row in water-integration config (not a remote path). */
    public static final String PLATFORM_CODE = "GIS";

    private final WaterIntegrationConfigMapper configMapper;
    private final ConcurrentHashMap<String, CachedToken> tokenCache = new ConcurrentHashMap<>();

    public boolean isConfigured() {
        ResolvedGis cfg = resolve();
        return cfg.enabled()
            && StringUtils.isNotBlank(cfg.baseUrl())
            && StringUtils.isNotBlank(cfg.iframePath())
            && StringUtils.isNotBlank(cfg.tokenPath())
            && StringUtils.isNotBlank(cfg.username())
            && StringUtils.isNotBlank(cfg.password())
            && StringUtils.isNotBlank(cfg.appKey());
    }

    /** Build iframe URL with token; empty when GIS is not configured. */
    public String buildIframeUrl() {
        ResolvedGis cfg = resolve();
        if (!cfg.enabled()
            || StringUtils.isBlank(cfg.baseUrl())
            || StringUtils.isBlank(cfg.iframePath())
            || StringUtils.isBlank(cfg.tokenPath())
            || StringUtils.isBlank(cfg.username())
            || StringUtils.isBlank(cfg.password())
            || StringUtils.isBlank(cfg.appKey())) {
            return "";
        }
        String token = obtainToken(cfg);
        if (StringUtils.isBlank(token)) {
            throw new ServiceException("GIS token exchange failed");
        }
        String iframeBase = joinUrl(cfg.baseUrl(), cfg.iframePath());
        String sep = iframeBase.contains("?") ? "&" : "?";
        String hash = StringUtils.isNotBlank(cfg.hashRoute()) ? cfg.hashRoute().trim() : "/queryAffectedUsers";
        if (!hash.startsWith("/")) {
            hash = "/" + hash;
        }
        return iframeBase + sep + "token=" + URLEncoder.encode(token, StandardCharsets.UTF_8) + "#" + hash;
    }

    private String obtainToken(ResolvedGis cfg) {
        String cacheKey = cfg.baseUrl() + "|" + cfg.username() + "|" + cfg.password() + "|" + cfg.appKey();
        CachedToken cached = tokenCache.get(cacheKey);
        if (cached != null && cached.usable()) {
            return cached.token();
        }
        if (cached != null) {
            tokenCache.remove(cacheKey, cached);
        }
        PublicKeyBundle key = issuePublicKey(cfg);
        String encUser = rsaEncrypt(key.publicKeyPem(), cfg.username());
        String encPass = rsaEncrypt(key.publicKeyPem(), cfg.password());
        String tokenUrl = joinUrl(cfg.baseUrl(), cfg.tokenPath());
        String form = "rsaKey=" + urlEncode(key.rsaKey())
            + "&username=" + urlEncode(encUser)
            + "&password=" + urlEncode(encPass)
            + "&grant_type=encryption";
        try {
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(tokenUrl))
                .timeout(Duration.ofMillis(cfg.timeoutMs()))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Authorization", "Basic " + cfg.appKey())
                .POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8))
                .build();
            String raw = send(request, cfg.timeoutMs());
            String token = extractToken(raw);
            if (StringUtils.isBlank(token)) {
                throw new ServiceException("GIS oauth missing token: " + abbreviate(raw));
            }
            long expireAt = System.currentTimeMillis() + resolveTtlMs(raw) - 60_000L;
            if (expireAt <= System.currentTimeMillis()) {
                expireAt = System.currentTimeMillis() + 5 * 60_000L;
            }
            tokenCache.put(cacheKey, new CachedToken(token, expireAt));
            return token;
        } catch (ServiceException e) {
            throw e;
        } catch (Exception e) {
            throw new ServiceException("GIS oauth failed: " + safeMsg(e));
        }
    }

    private PublicKeyBundle issuePublicKey(ResolvedGis cfg) {
        LinkedHashSet<String> paths = new LinkedHashSet<>();
        if (StringUtils.isNotBlank(cfg.publicKeyPath())) {
            paths.add(cfg.publicKeyPath().trim());
        }
        // common alternates when remark omits publicKeyPath
        paths.add("/main/auth/token/issuePublicKey");
        paths.add("/auth/token/issuePublicKey");
        ServiceException last = null;
        for (String path : paths) {
            if (StringUtils.isBlank(path)) {
                continue;
            }
            String url = joinUrl(cfg.baseUrl(), path);
            try {
                HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofMillis(cfg.timeoutMs()))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{}", StandardCharsets.UTF_8))
                    .build();
                String raw = send(request, cfg.timeoutMs());
                Map<String, Object> data = unwrapPayload(parseMap(raw));
                String rsaKey = text(data, "rsaKey", "rsa_key", "keyId", "key");
                String publicKey = text(data, "publicKey", "public_key", "pubKey");
                if (StringUtils.isBlank(publicKey)) {
                    last = new ServiceException("GIS publicKey missing: " + abbreviate(raw));
                    continue;
                }
                if (StringUtils.isBlank(rsaKey)) {
                    rsaKey = text(data, "id");
                }
                if (StringUtils.isBlank(rsaKey)) {
                    last = new ServiceException("GIS rsaKey missing: " + abbreviate(raw));
                    continue;
                }
                return new PublicKeyBundle(rsaKey, publicKey);
            } catch (ServiceException e) {
                last = e;
            } catch (Exception e) {
                last = new ServiceException("GIS public key failed: " + safeMsg(e));
            }
        }
        throw last != null ? last : new ServiceException("GIS public key failed");
    }

    private static String rsaEncrypt(String publicKeyPem, String plain) {
        try {
            String normalized = publicKeyPem
                .replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "")
                .replaceAll("\\s", "");
            byte[] keyBytes = Base64.getDecoder().decode(normalized);
            PublicKey pub = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(keyBytes));
            Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
            cipher.init(Cipher.ENCRYPT_MODE, pub);
            return Base64.getEncoder().encodeToString(cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new ServiceException("GIS RSA encrypt failed: " + safeMsg(e));
        }
    }

    private ResolvedGis resolve() {
        WaterIntegrationConfig config = configMapper.selectOne(Wrappers.<WaterIntegrationConfig>lambdaQuery().last("LIMIT 1"));
        List<WaterDtos.EndpointConfig> endpoints = mergeEndpoints(config);
        List<WaterDtos.PlatformConfig> platforms = mergePlatforms(config);

        WaterDtos.EndpointConfig endpoint = null;
        for (WaterDtos.EndpointConfig item : endpoints) {
            if (item != null && ENDPOINT_KEY.equals(item.getKey())) {
                endpoint = item;
                break;
            }
        }
        boolean enabled = endpoint == null || endpoint.getEnabled() == null || Boolean.TRUE.equals(endpoint.getEnabled());

        String platformCode = endpoint != null && StringUtils.isNotBlank(endpoint.getPlatformCode())
            ? endpoint.getPlatformCode().trim()
            : PLATFORM_CODE;
        WaterDtos.PlatformConfig platform = findPlatform(platforms, platformCode);
        if (platform == null) {
            platform = findPlatform(WaterDefaults.platforms(), PLATFORM_CODE);
        }

        String baseUrl = platform != null && StringUtils.isNotBlank(platform.getBaseUrl())
            ? platform.getBaseUrl().trim()
            : "";
        while (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }

        // endpoint.path = iframe path (or full iframe URL)
        String iframePath = "";
        if (endpoint != null && StringUtils.isNotBlank(endpoint.getPath())) {
            String path = endpoint.getPath().trim();
            if (path.startsWith("http://") || path.startsWith("https://")) {
                try {
                    URI uri = URI.create(path);
                    if (StringUtils.isBlank(baseUrl) && uri.getScheme() != null && uri.getHost() != null) {
                        int port = uri.getPort();
                        baseUrl = uri.getScheme() + "://" + uri.getHost() + (port > 0 ? ":" + port : "");
                    }
                    iframePath = uri.getPath() == null ? "" : uri.getPath();
                } catch (Exception ignored) {
                    iframePath = path;
                }
            } else {
                iframePath = path.startsWith("/") ? path : "/" + path;
            }
        }

        Map<String, String> extras = parseRemarkExtras(platform != null ? platform.getRemark() : null);

        String username = platform != null && StringUtils.isNotBlank(platform.getUsername())
            ? platform.getUsername().trim() : "";
        String password = platform != null && StringUtils.isNotBlank(platform.getPassword())
            ? platform.getPassword() : "";
        // authSecret stores OAuth Basic appKey (already Base64)
        String appKey = platform != null && StringUtils.isNotBlank(platform.getAuthSecret())
            ? platform.getAuthSecret().trim() : "";
        String tokenPath = platform != null && StringUtils.isNotBlank(platform.getTokenUrl())
            ? platform.getTokenUrl().trim() : "";
        if (StringUtils.isNotBlank(tokenPath) && !tokenPath.startsWith("http") && !tokenPath.startsWith("/")) {
            tokenPath = "/" + tokenPath;
        }
        String publicKeyPath = firstNonBlank(extras.get("publicKeyPath"), extras.get("public_key_path"));
        String hashRoute = firstNonBlank(extras.get("hashRoute"), extras.get("hash_route"));
        int timeoutMs = platform != null && platform.getTimeoutMs() != null ? Math.max(platform.getTimeoutMs(), 8000) : 15000;
        if (platform != null && Boolean.FALSE.equals(platform.getEnabled())) {
            enabled = false;
        }
        return new ResolvedGis(enabled, baseUrl, iframePath, tokenPath, publicKeyPath,
            hashRoute, username, password, appKey, timeoutMs);
    }

    /** remark JSON: {"publicKeyPath":"/main/auth/token/issuePublicKey","hashRoute":"/queryAffectedUsers"} */
    private static Map<String, String> parseRemarkExtras(String remark) {
        if (StringUtils.isBlank(remark)) {
            return Map.of();
        }
        String text = remark.trim();
        if (!text.startsWith("{")) {
            return Map.of();
        }
        try {
            Map<String, Object> map = parseMap(text);
            Map<String, String> out = new LinkedHashMap<>();
            for (Map.Entry<String, Object> e : map.entrySet()) {
                if (e.getKey() != null && e.getValue() != null && StringUtils.isNotBlank(String.valueOf(e.getValue()))) {
                    out.put(e.getKey(), String.valueOf(e.getValue()).trim());
                }
            }
            return out;
        } catch (Exception ignored) {
            return Map.of();
        }
    }

    private static String firstNonBlank(String... values) {
        if (values == null) {
            return "";
        }
        for (String value : values) {
            if (StringUtils.isNotBlank(value)) {
                return value.trim();
            }
        }
        return "";
    }

    private static WaterDtos.PlatformConfig findPlatform(List<WaterDtos.PlatformConfig> platforms, String code) {
        if (platforms == null || StringUtils.isBlank(code)) {
            return null;
        }
        for (WaterDtos.PlatformConfig item : platforms) {
            if (item != null && code.equals(item.getCode())) {
                return item;
            }
        }
        return null;
    }

    private List<WaterDtos.EndpointConfig> mergeEndpoints(WaterIntegrationConfig config) {
        Map<String, WaterDtos.EndpointConfig> map = new LinkedHashMap<>();
        for (WaterDtos.EndpointConfig item : WaterDefaults.endpoints()) {
            map.put(item.getKey(), item);
        }
        if (config != null && StringUtils.isNotBlank(config.getEndpointsJson())) {
            try {
                List<WaterDtos.EndpointConfig> stored = JsonUtils.parseObject(config.getEndpointsJson(),
                    new TypeReference<List<WaterDtos.EndpointConfig>>() {
                    });
                if (stored != null) {
                    for (WaterDtos.EndpointConfig item : stored) {
                        if (item != null && StringUtils.isNotBlank(item.getKey())) {
                            map.put(item.getKey(), item);
                        }
                    }
                }
            } catch (Exception ignored) {
                // keep defaults
            }
        }
        return new ArrayList<>(map.values());
    }

    private List<WaterDtos.PlatformConfig> mergePlatforms(WaterIntegrationConfig config) {
        Map<String, WaterDtos.PlatformConfig> map = new LinkedHashMap<>();
        for (WaterDtos.PlatformConfig item : WaterDefaults.platforms()) {
            map.put(item.getCode(), item);
        }
        if (config != null && StringUtils.isNotBlank(config.getPlatformsJson())) {
            try {
                List<WaterDtos.PlatformConfig> stored = JsonUtils.parseObject(config.getPlatformsJson(),
                    new TypeReference<List<WaterDtos.PlatformConfig>>() {
                    });
                if (stored != null) {
                    for (WaterDtos.PlatformConfig item : stored) {
                        if (item != null && StringUtils.isNotBlank(item.getCode())) {
                            map.put(item.getCode(), item);
                        }
                    }
                }
            } catch (Exception ignored) {
                // keep defaults
            }
        }
        return new ArrayList<>(map.values());
    }

    private static String send(HttpRequest request, int timeoutMs) throws Exception {
        HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofMillis(timeoutMs))
            .version(HttpClient.Version.HTTP_1_1)
            .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() >= 200 && response.statusCode() < 300) {
            return response.body() == null ? "" : response.body();
        }
        throw new ServiceException("HTTP " + response.statusCode() + ": " + abbreviate(response.body()));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> parseMap(String raw) {
        if (StringUtils.isBlank(raw)) {
            return Map.of();
        }
        try {
            Object parsed = JsonUtils.parseObject(raw, Object.class);
            if (parsed instanceof Map<?, ?> map) {
                return (Map<String, Object>) map;
            }
        } catch (Exception ignored) {
            // ignore
        }
        return Map.of();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        if (value instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        return null;
    }

    private static String extractToken(String raw) {
        Map<String, Object> map = parseMap(raw);
        Object token = firstText(map, "access_token", "accessToken", "token");
        if (token != null) {
            return String.valueOf(token);
        }
        Map<String, Object> data = unwrapPayload(map);
        token = firstText(data, "access_token", "accessToken", "token");
        return token == null ? null : String.valueOf(token);
    }

    private static long resolveTtlMs(String raw) {
        Map<String, Object> map = parseMap(raw);
        Long seconds = asLong(map.get("expires_in"));
        if (seconds == null) {
            seconds = asLong(map.get("expiresIn"));
        }
        if (seconds == null) {
            Map<String, Object> data = unwrapPayload(map);
            seconds = asLong(data.get("expires_in"));
            if (seconds == null) {
                seconds = asLong(data.get("expiresIn"));
            }
        }
        if (seconds == null || seconds <= 0) {
            return 30 * 60_000L;
        }
        return seconds * 1000L;
    }

    /** 威派格接口把业务字段放在 resultData，兼容 data 和顶层字段。 */
    private static Map<String, Object> unwrapPayload(Map<String, Object> map) {
        if (map == null || map.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> data = asMap(map.get("data"));
        if (data != null && !data.isEmpty()) {
            return data;
        }
        Map<String, Object> resultData = asMap(map.get("resultData"));
        if (resultData != null && !resultData.isEmpty()) {
            return resultData;
        }
        return map;
    }

    private static Long asLong(Object value) {
        if (value instanceof Number n) {
            return n.longValue();
        }
        if (value != null) {
            try {
                return Long.parseLong(String.valueOf(value).trim());
            } catch (Exception ignored) {
                return null;
            }
        }
        return null;
    }

    private static Object firstText(Map<String, Object> map, String... keys) {
        for (String key : keys) {
            Object value = map.get(key);
            if (value != null && StringUtils.isNotBlank(String.valueOf(value))) {
                return value;
            }
        }
        return null;
    }

    private static String text(Map<String, Object> map, String... keys) {
        Object value = firstText(map, keys);
        return value == null ? null : String.valueOf(value).trim();
    }

    private static String joinUrl(String base, String path) {
        if (StringUtils.isBlank(path)) {
            return base;
        }
        if (path.startsWith("http://") || path.startsWith("https://")) {
            return path;
        }
        if (base.endsWith("/") && path.startsWith("/")) {
            return base.substring(0, base.length() - 1) + path;
        }
        if (!base.endsWith("/") && !path.startsWith("/")) {
            return base + "/" + path;
        }
        return base + path;
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }

    private static String abbreviate(String text) {
        if (text == null) {
            return "";
        }
        String t = text.trim();
        return t.length() <= 240 ? t : t.substring(0, 240) + "...";
    }

    private static String safeMsg(Exception e) {
        String msg = e.getMessage();
        return StringUtils.isBlank(msg) ? e.getClass().getSimpleName() : msg;
    }

    private record PublicKeyBundle(String rsaKey, String publicKeyPem) {
    }

    private record ResolvedGis(
        boolean enabled,
        String baseUrl,
        String iframePath,
        String tokenPath,
        String publicKeyPath,
        String hashRoute,
        String username,
        String password,
        String appKey,
        int timeoutMs
    ) {
    }

    private record CachedToken(String token, long expireAtMs) {
        boolean usable() {
            return StringUtils.isNotBlank(token) && System.currentTimeMillis() < expireAtMs;
        }
    }
}
