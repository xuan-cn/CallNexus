package org.dromara.ai.provider;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.ai.domain.AiSpeechProvider;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.StringUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

@Component
@Slf4j
@RequiredArgsConstructor
public class CustomHttpTtsProvider implements TtsProvider {
    private static final String TYPE = "CUSTOM_HTTP";
    static final String QWEN3_INSTRUCTIONS = "吐字清晰，发音标准，语调平稳，像客服热线播报，不要撒娇，不要夸张起伏。";
    private final ObjectMapper mapper;
    private final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
        .connectTimeout(Duration.ofSeconds(10)).build();

    @Override
    public String providerType() {
        return TYPE;
    }

    @Override
    public TtsGenerateResult generate(AiSpeechProvider provider, TtsGenerateRequest request) {
        if (StringUtils.isBlank(provider.getEndpointUrl())) {
            throw new ServiceException("TTS Provider 请求地址不能为空");
        }
        if (provider.getEndpointUrl().contains("dashscope.aliyuncs.com")) {
            throw new ServiceException("当前请求地址是阿里云百炼 DashScope，请将服务商类型改为 ALIYUN_DASHSCOPE，不要使用通用HTTP类型直连阿里云");
        }
        HttpRequest httpRequest = buildRequest(provider, request, false);
        HttpResponse<byte[]> response = send(client, httpRequest);
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new ServiceException("TTS 服务响应失败，HTTP状态码=" + response.statusCode());
        }
        String contentType = response.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse("application/octet-stream");
        byte[] body = response.body();
        if (contentType.contains(MediaType.APPLICATION_JSON_VALUE)) {
            return downloadFromJson(client, body, provider);
        }
        return new TtsGenerateResult(body, contentType, suffix(contentType, provider.getDefaultFormat()), null);
    }

    HttpRequest buildRequest(AiSpeechProvider provider, TtsGenerateRequest request, boolean stream) {
        Map<String, Object> payload = qwen3(provider) ? qwen3Payload(provider, request, stream) : customPayload(request, stream);
        byte[] json;
        try {
            json = mapper.writeValueAsBytes(payload);
        } catch (IOException e) {
            throw new ServiceException("TTS 请求序列化失败");
        }
        HttpRequest.Builder builder = HttpRequest.newBuilder(validateEndpoint(provider.getEndpointUrl()))
            .timeout(Duration.ofSeconds(timeout(provider)))
            .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
            .POST(HttpRequest.BodyPublishers.ofByteArray(json));
        applyAuth(provider, builder);
        return builder.build();
    }

    private TtsGenerateResult downloadFromJson(HttpClient client, byte[] body, AiSpeechProvider provider) {
        String audioUrl;
        try {
            var json = mapper.readTree(body);
            audioUrl = json.path("audioUrl").asText(json.path("url").asText(""));
        } catch (IOException e) {
            throw new ServiceException("TTS 返回的 JSON 无效");
        }
        if (StringUtils.isBlank(audioUrl) || "null".equals(audioUrl)) {
            throw new ServiceException("TTS 服务返回 JSON 但未包含 audioUrl");
        }
        URI origin = validateEndpoint(provider.getEndpointUrl());
        URI download = origin.resolve(audioUrl);
        boolean sameOrigin = origin.getScheme().equalsIgnoreCase(download.getScheme())
            && origin.getRawAuthority().equalsIgnoreCase(download.getRawAuthority());
        if (!sameOrigin && Boolean.TRUE.equals(provider.getStreamingTtsEnabled())) {
            throw new ServiceException("通用 HTTP 实时合成仅支持同源音频地址");
        }
        HttpRequest.Builder builder = HttpRequest.newBuilder(download)
            .timeout(Duration.ofSeconds(timeout(provider)))
            .GET();
        if (sameOrigin) applyAuth(provider, builder);
        HttpResponse<byte[]> response = send(client, builder.build());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new ServiceException("下载 TTS 音频失败，HTTP状态码=" + response.statusCode());
        }
        String contentType = response.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse("application/octet-stream");
        return new TtsGenerateResult(response.body(), contentType, suffix(contentType, provider.getDefaultFormat()), null);
    }

    private Map<String, Object> customPayload(TtsGenerateRequest request, boolean stream) {
        Map<String, Object> payload = new LinkedHashMap<>();
        if (stream) payload.put("stream", true);
        payload.put("text", request.text());
        payload.put("voice", request.voice());
        payload.put("format", request.format());
        payload.put("sampleRate", request.sampleRate());
        payload.put("businessType", request.businessType());
        payload.put("metadata", request.metadata());
        return payload;
    }

    private Map<String, Object> qwen3Payload(AiSpeechProvider provider, TtsGenerateRequest request, boolean stream) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", qwen3Model(provider));
        payload.put("input", request.text());
        payload.put("voice", qwen3Voice(request.voice()));
        payload.put("language", qwen3Option(provider, "language", "Chinese"));
        payload.put("task_type", qwen3Option(provider, "taskType", "CustomVoice"));
        payload.put("response_format", stream || "pcm".equalsIgnoreCase(request.format()) ? "pcm" : "wav");
        payload.put("speed", qwen3Option(provider, "speed", String.valueOf(1)));
        payload.put("temperature", qwen3Option(provider, "temperature", String.valueOf(0.3)));
        payload.put("top_p", qwen3Option(provider, "topP", String.valueOf(0.8)));
        if (stream) {
            payload.put("stream", true);
            payload.put("stream_format", "audio");
        }
        payload.put("instructions", qwen3Option(provider, "instructions", QWEN3_INSTRUCTIONS));
        return payload;
    }

    static boolean qwen3(AiSpeechProvider provider) {
        if (provider == null) return false;
        if (isQwen3Model(provider.getTtsModel()) || isQwen3Model(provider.getStreamingTtsModel())) return true;
        if (qwen3OptionEnabled(provider.getStreamingTtsOptionsJson())) return true;
        return speechEndpoint(provider.getEndpointUrl()) || speechEndpoint(provider.getStreamingTtsEndpointUrl());
    }

    private static boolean isQwen3Model(String model) {
        return "qwen3-tts".equalsIgnoreCase(StringUtils.trimToEmpty(model));
    }

    private static boolean speechEndpoint(String endpoint) {
        return StringUtils.trimToEmpty(endpoint).contains("/v1/audio/speech");
    }

    private static boolean qwen3OptionEnabled(String optionsJson) {
        if (StringUtils.isBlank(optionsJson)) return false;
        try {
            var options = new ObjectMapper().readTree(optionsJson);
            return options.path("qwen3Tts").asBoolean(false)
                || "qwen3-tts".equalsIgnoreCase(options.path("protocol").asText(""));
        } catch (IOException ignored) {
            return false;
        }
    }

    private String qwen3Model(AiSpeechProvider provider) {
        if (isQwen3Model(provider.getStreamingTtsModel())) return provider.getStreamingTtsModel().trim();
        if (isQwen3Model(provider.getTtsModel())) return provider.getTtsModel().trim();
        return "qwen3-tts";
    }

    private String qwen3Voice(String voice) {
        String value = StringUtils.trimToEmpty(voice);
        return StringUtils.isBlank(value) || "default".equalsIgnoreCase(value) ? "vivian" : value.toLowerCase();
    }

    private String qwen3Option(AiSpeechProvider provider, String key, String fallback) {
        String optionsJson = provider.getStreamingTtsOptionsJson();
        if (StringUtils.isBlank(optionsJson)) return fallback;
        try {
            String value = mapper.readTree(optionsJson).path(key).asText("");
            return StringUtils.isBlank(value) ? fallback : value;
        } catch (IOException ignored) {
            return fallback;
        }
    }

    static URI validateEndpoint(String endpoint) {
        try {
            URI uri = URI.create(StringUtils.trimToEmpty(endpoint));
            if (uri.getHost() != null && uri.getUserInfo() == null && uri.getFragment() == null
                && ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                && !"dashscope.aliyuncs.com".equalsIgnoreCase(uri.getHost())) return uri;
        } catch (IllegalArgumentException ignored) {
            // Do not log the address or query parameters.
        }
        throw new ServiceException("通用 HTTP TTS 请填写完整的 HTTP/HTTPS 合成地址");
    }

    HttpResponse<java.io.InputStream> stream(HttpRequest request) throws IOException, InterruptedException {
        return client.send(request, HttpResponse.BodyHandlers.ofInputStream());
    }

    private HttpResponse<byte[]> send(HttpClient client, HttpRequest request) {
        try {
            return client.send(request, HttpResponse.BodyHandlers.ofByteArray());
        } catch (IOException exception) {
            throw new ServiceException("请求 TTS 服务失败：" + exception.getMessage());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ServiceException("请求 TTS 服务被中断");
        }
    }

    private void applyAuth(AiSpeechProvider provider, HttpRequest.Builder builder) {
        if (StringUtils.isBlank(provider.getAuthType()) || "NONE".equalsIgnoreCase(provider.getAuthType())) {
            return;
        }
        if (StringUtils.isBlank(provider.getAuthToken())) {
            throw new ServiceException("TTS Provider 已配置认证方式但 Token 为空");
        }
        if ("BEARER".equalsIgnoreCase(provider.getAuthType())) {
            builder.header(HttpHeaders.AUTHORIZATION, "Bearer " + provider.getAuthToken());
            return;
        }
        if ("HEADER".equalsIgnoreCase(provider.getAuthType())) {
            String headerName = StringUtils.isBlank(provider.getAuthHeaderName()) ? "X-Api-Key" : provider.getAuthHeaderName();
            builder.header(headerName, provider.getAuthToken());
        }
    }

    private int timeout(AiSpeechProvider provider) {
        return provider.getTimeoutSeconds() == null || provider.getTimeoutSeconds() <= 0 ? 30 : provider.getTimeoutSeconds();
    }

    private String suffix(String contentType, String defaultFormat) {
        if (contentType != null) {
            if (contentType.contains("wav")) return ".wav";
            if (contentType.contains("mpeg") || contentType.contains("mp3")) return ".mp3";
            if (contentType.contains("ogg")) return ".ogg";
        }
        return "." + (StringUtils.isBlank(defaultFormat) ? "wav" : defaultFormat.replace(".", ""));
    }
}
