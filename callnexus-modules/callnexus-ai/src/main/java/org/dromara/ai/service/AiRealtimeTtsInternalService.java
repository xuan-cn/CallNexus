package org.dromara.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.extern.slf4j.Slf4j;
import org.dromara.ai.domain.AiSpeechProvider;
import org.dromara.ai.domain.request.AiRealtimeTtsRequest;
import org.dromara.ai.mapper.AiSpeechProviderMapper;
import org.dromara.ai.provider.StreamingTtsListener;
import org.dromara.ai.provider.StreamingTtsProvider;
import org.dromara.ai.provider.StreamingTtsProviderRegistry;
import org.dromara.ai.provider.StreamingTtsRequest;
import org.dromara.ai.provider.StreamingTtsSession;
import org.dromara.ai.provider.Pcm16AudioNormalizer;
import org.dromara.ai.provider.TtsGenerateRequest;
import org.dromara.ai.provider.TtsGenerateResult;
import org.dromara.ai.provider.TtsProviderRegistry;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.resource.node.service.FreeSwitchNodeQueryService;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
    import java.util.concurrent.atomic.AtomicReference;

@Service
@Slf4j
public class AiRealtimeTtsInternalService {

    private static final int DEFAULT_SAMPLE_RATE = 8000;
    private static final int MAX_TEXT_LENGTH = 2000;
    private static final int MAX_CACHE_ENTRIES = 256;
    private static final int MAX_CACHE_PCM_BYTES = 320_000;
    private static final long FIRST_AUDIO_TIMEOUT_SECONDS = 15L;
    private static final long STREAM_AUDIO_IDLE_TIMEOUT_SECONDS = 10L;

    private final FreeSwitchNodeQueryService nodeQueryService;
    private final AiSpeechProviderMapper providerMapper;
    private final TtsProviderRegistry ttsProviderRegistry;
    private final StreamingTtsProviderRegistry streamingTtsProviderRegistry;
    private final Pcm16AudioNormalizer audioNormalizer;
    private final ThreadPoolTaskScheduler aiRealtimeScheduler;
    private final Map<String, CachedAudio> audioCache = new ConcurrentHashMap<>();

    public AiRealtimeTtsInternalService(FreeSwitchNodeQueryService nodeQueryService,
                                        AiSpeechProviderMapper providerMapper,
                                        TtsProviderRegistry ttsProviderRegistry,
                                        StreamingTtsProviderRegistry streamingTtsProviderRegistry,
                                        Pcm16AudioNormalizer audioNormalizer,
                                        @Qualifier("aiRealtimeScheduler") ThreadPoolTaskScheduler aiRealtimeScheduler) {
        this.nodeQueryService = nodeQueryService;
        this.providerMapper = providerMapper;
        this.ttsProviderRegistry = ttsProviderRegistry;
        this.streamingTtsProviderRegistry = streamingTtsProviderRegistry;
        this.audioNormalizer = audioNormalizer;
        this.aiRealtimeScheduler = aiRealtimeScheduler;
    }

    public RealtimeTtsAudio generate(String nodeCode, String nodeToken, AiRealtimeTtsRequest request) {
        validateRequest(nodeCode, nodeToken, request);
        Long nodeId = nodeQueryService.resolveEnabledNodeIdByAgentToken(request.getTenantId(), nodeCode, nodeToken);
        if (nodeId == null) {
            throw new ServiceException("AI 实时 TTS 节点鉴权失败");
        }
        return TenantHelper.dynamic(request.getTenantId(), () -> generateInTenant(nodeId, request));
    }

    /**
     * 供 WS 流式端点（{@code AiRealtimeTtsStreamWebSocketHandler}）使用的入口。
     * 跳过节点鉴权（WS 侧另行处理），只做租户级合成。
     */
    public RealtimeTtsAudio generateForStream(AiRealtimeTtsRequest request) {
        if (request == null || StringUtils.isBlank(request.getTenantId()) || StringUtils.isBlank(request.getText())) {
            throw new ServiceException("AI 实时 TTS 请求参数不合法");
        }
        return generateInTenant(null, request);
    }

    /**
     * 查询已经预生成的实时语音。只读缓存，不触发厂商调用。
     */
    public RealtimeTtsAudio findCachedForStream(AiRealtimeTtsRequest request) {
        if (request == null || StringUtils.isBlank(request.getTenantId()) || StringUtils.isBlank(request.getText())) {
            return null;
        }
        AiSpeechProvider provider = defaultRealtimeProvider();
        String outputFormat = normalizeFormat(request.getFormat());
        int sampleRate = request.getSampleRate() == null || request.getSampleRate() <= 0
            ? DEFAULT_SAMPLE_RATE : request.getSampleRate();
        String voice = realtimeVoice(request, provider);
        if (!RealtimeTtsCachePolicy.reusable(request.getText())) {
            return null;
        }
        String cacheKey = cacheKey(request.getTenantId(), provider, voice, outputFormat, sampleRate, request.getText());
        CachedAudio cached = audioCache.get(cacheKey);
        if (cached == null) {
            return null;
        }
        if (cached.expired()) {
            audioCache.remove(cacheKey, cached);
            return null;
        }
        return cached.audio();
    }

    /**
     * 真正的流式 TTS 入口：走 {@link StreamingTtsProvider}，逐 chunk 通过 listener 回调裸 PCM。
     *
     * <p>未配置默认流式 TTS 时抛 {@link ServiceException}，由上层（WS handler）决定是否
     * 回退到 {@link #generateForStream(AiRealtimeTtsRequest)} 的 HTTP 一次性合成路径。</p>
     *
     * <p>为避免 provider 永不回调导致 session 泄漏，方法内按服务商超时时间检测音频空闲。
     * 每次收到音频都会刷新活动时间，只有连续无音频达到阈值才关闭 session。该超时不能按整段
     * 总时长计算，否则长文本在正常持续返回 PCM 时也会被错误中断。</p>
     *
     * <p>固定话术和公开答复在完整合成后缓存 PCM；带客户具体值的句子不入库。</p>
     */
    public StreamingExecution generateStream(AiRealtimeTtsRequest request, StreamingTtsListener listener) {
        return generateStream(request, listener, false);
    }

    long nowNanos() {
        return System.nanoTime();
    }

    public StreamingExecution generateStream(AiRealtimeTtsRequest request, StreamingTtsListener listener, boolean cacheOpening) {
        return generateStream(request, listener, cacheOpening, true, new StreamingExecution());
    }

    void generatePreview(AiRealtimeTtsRequest request, StreamingTtsListener listener, StreamingExecution execution) {
        generateStream(request, listener, false, false, execution);
    }

    private StreamingExecution generateStream(AiRealtimeTtsRequest request, StreamingTtsListener listener,
                                               boolean cacheOpening, boolean allowCache, StreamingExecution execution) {
        if (listener == null) {
            throw new ServiceException("AI 实时 TTS 流式合成缺少监听器");
        }
        if (request == null || StringUtils.isBlank(request.getTenantId()) || StringUtils.isBlank(request.getText())) {
            throw new ServiceException("AI 实时 TTS 请求参数不合法");
        }
        if (request.getText().length() > MAX_TEXT_LENGTH) {
            throw new ServiceException("合成文本不能超过" + MAX_TEXT_LENGTH + "个字符");
        }

        AiSpeechProvider provider = defaultStreamingRealtimeProvider();
        StreamingTtsProvider streamingProvider = streamingTtsProviderRegistry.get(provider.getProviderType());

        // 用户已确认走 raw PCM，handler 侧不需要剥 WAV 头。
        String format = "pcm";
        Integer sampleRate = request.getSampleRate();
        String voice = "CUSTOM_HTTP".equals(provider.getProviderType()) ? realtimeVoice(request, provider) : request.getVoice();
        StreamingTtsRequest streamingRequest = new StreamingTtsRequest(voice, format, sampleRate, Map.of());
        boolean cacheAudio = allowCache && sampleRate != null && sampleRate > 0
            && (cacheOpening || RealtimeTtsCachePolicy.cacheable(request.getText()));
        String streamCacheKey = cacheAudio
            ? cacheKey(request.getTenantId(), provider, normalizeVoice(voice, provider.getDefaultVoice()),
                format, sampleRate, request.getText()) : null;

        if (execution.isFinished()) return execution;
        AtomicBoolean timedOut = new AtomicBoolean();
        AtomicBoolean firstAudioReceived = new AtomicBoolean();
        AtomicLong lastAudioActivityNanos = new AtomicLong(nowNanos());
        StreamingTtsListener wrapped = new StreamingTtsListener() {
            private ByteArrayOutputStream cachedAudio = streamCacheKey == null ? null : new ByteArrayOutputStream();

            @Override
            public void onStarted() {
                safeInvoke(listener::onStarted, "onStarted");
            }

            @Override
            public synchronized void onAudio(byte[] audioBytes) {
                if (execution.isFinished() || timedOut.get()) {
                    return;
                }
                firstAudioReceived.set(true);
                lastAudioActivityNanos.set(nowNanos());
                if (cachedAudio != null && audioBytes != null) {
                    if (audioBytes.length > MAX_CACHE_PCM_BYTES - cachedAudio.size()) cachedAudio = null;
                    else cachedAudio.writeBytes(audioBytes);
                }
                try {
                    listener.onAudio(audioBytes);
                } catch (Exception exception) {
                    log.warn("AI 实时 TTS 流式 onAudio 回调异常", exception);
                }
            }

            @Override
            public synchronized void onCompleted() {
                if (!execution.markFinished()) {
                    return;
                }
                if (cachedAudio != null && cachedAudio.size() > 0 && cachedAudio.size() % 2 == 0) {
                    putCache(streamCacheKey, new RealtimeTtsAudio(cachedAudio.toByteArray(),
                        "audio/L16;rate=" + sampleRate + ";channels=1"));
                }
                safeInvoke(listener::onCompleted, "onCompleted");
                execution.releaseResources();
            }

            @Override
            public void onError(String message) {
                if (!execution.markFinished()) {
                    return;
                }
                try {
                    listener.onError(message);
                } catch (Exception exception) {
                    log.warn("AI 实时 TTS 流式 onError 回调异常", exception);
                }
                execution.releaseResources();
            }
        };

        StreamingTtsSession session;
        try {
            session = streamingProvider.open(provider, streamingRequest, wrapped);
        } catch (Exception exception) {
            throw new ServiceException("打开流式 TTS 会话失败：" + rootMessage(exception));
        }
        execution.attachSession(session);
        if (execution.isFinished()) return execution;

        long firstAudioWaitStartedNanos;
        try {
            session.append(request.getText());
            session.commit();
            firstAudioWaitStartedNanos = nowNanos();
        } catch (Exception exception) {
            // 若发送控制事件本身失败，立刻走 onError 收尾。
            wrapped.onError("发送流式 TTS 事件失败：" + rootMessage(exception));
            throw new ServiceException("发送流式 TTS 事件失败：" + rootMessage(exception));
        }

        try {
            ScheduledFuture<?> timer = aiRealtimeScheduler.scheduleWithFixedDelay(() -> {
                if (execution.isFinished()) {
                    return;
                }
                long now = nowNanos();
                boolean waitingFirstAudio = !firstAudioReceived.get();
                long timeoutSeconds = waitingFirstAudio
                    ? FIRST_AUDIO_TIMEOUT_SECONDS : STREAM_AUDIO_IDLE_TIMEOUT_SECONDS;
                long idleNanos = waitingFirstAudio
                    ? now - firstAudioWaitStartedNanos : now - lastAudioActivityNanos.get();
                if (idleNanos < Duration.ofSeconds(timeoutSeconds).toNanos()) {
                    return;
                }
                if (!timedOut.compareAndSet(false, true)) {
                    return;
                }
                String stage = waitingFirstAudio ? "" : "连续音频";
                log.warn("AI 实时 TTS {}等待超过 {}s，强制关闭 session，providerCode={}",
                    stage, timeoutSeconds, provider.getProviderCode());
                wrapped.onError("流式 TTS " + stage + "等待超过" + timeoutSeconds + "秒");
            }, Duration.ofSeconds(1));
            execution.attachTimer(timer);
            if (!execution.isFinished()) session.finish();
        } catch (Exception exception) {
            wrapped.onError("结束流式 TTS 输入失败：" + rootMessage(exception));
            throw new ServiceException("结束流式 TTS 输入失败：" + rootMessage(exception));
        }
        return execution;
    }

    /**
     * 一次上游流式 TTS 执行。下游 WebSocket 或通话被取消时必须同步关闭，
     * 避免遗留百炼连接和首包超时任务继续运行。
     */
    public static final class StreamingExecution implements AutoCloseable {
        private final AtomicBoolean finished = new AtomicBoolean();
        private final AtomicReference<StreamingTtsSession> session = new AtomicReference<>();
        private final AtomicReference<ScheduledFuture<?>> timer = new AtomicReference<>();

        private boolean markFinished() {
            return finished.compareAndSet(false, true);
        }

        public boolean isFinished() {
            return finished.get();
        }

        void attachSession(StreamingTtsSession value) {
            session.set(value);
            if (finished.get()) {
                closeQuietly(session.getAndSet(null));
            }
        }

        void attachTimer(ScheduledFuture<?> value) {
            timer.set(value);
            if (finished.get()) {
                cancelTimer(timer.getAndSet(null));
            }
        }

        void releaseResources() {
            cancelTimer(timer.getAndSet(null));
            closeQuietly(session.getAndSet(null));
        }

        public void cancel() {
            if (markFinished()) {
                releaseResources();
            }
        }

        @Override
        public void close() {
            cancel();
        }
    }

    private AiSpeechProvider defaultStreamingRealtimeProvider() {
        AiSpeechProvider provider = providerMapper.selectOne(new LambdaQueryWrapper<AiSpeechProvider>()
            .eq(AiSpeechProvider::getEnabled, true)
            .eq(AiSpeechProvider::getStreamingTtsEnabled, true)
            .eq(AiSpeechProvider::getDefaultStreamingTts, true)
            .last("limit 1"));
        if (provider == null) {
            throw new ServiceException("未配置默认流式 TTS 语音服务商");
        }
        // 校验 registry 中确实注册了对应的 StreamingTtsProvider；不匹配会抛异常
        streamingTtsProviderRegistry.get(provider.getProviderType());
        return provider;
    }

    private static void safeInvoke(Runnable action, String tag) {
        try {
            action.run();
        } catch (Exception exception) {
            log.warn("AI 实时 TTS 流式 {} 回调异常", tag, exception);
        }
    }

    private static void cancelTimer(ScheduledFuture<?> future) {
        if (future != null) {
            future.cancel(false);
        }
    }

    private static void closeQuietly(StreamingTtsSession session) {
        if (session == null) {
            return;
        }
        try {
            session.close();
        } catch (Exception exception) {
            log.debug("关闭流式 TTS session 异常：{}", exception.getMessage());
        }
    }

    private static String rootMessage(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        String message = current.getMessage();
        return StringUtils.isBlank(message) ? current.getClass().getSimpleName() : message;
    }

    private RealtimeTtsAudio generateInTenant(Long nodeId, AiRealtimeTtsRequest request) {
        AiSpeechProvider provider = defaultRealtimeProvider();
        String outputFormat = normalizeFormat(request.getFormat());
        int sampleRate = request.getSampleRate() == null || request.getSampleRate() <= 0
            ? DEFAULT_SAMPLE_RATE : request.getSampleRate();
        String providerFormat = "pcm".equals(outputFormat) ? "wav" : outputFormat;
        String voice = realtimeVoice(request, provider);
        log.info("AI MRCP TTS 路由，providerCode={}，type={}，mode=HTTP，sampleRate={}",
            provider.getProviderCode(), provider.getProviderType(), sampleRate);
        String cacheKey = cacheKey(request.getTenantId(), provider, voice, outputFormat, sampleRate, request.getText());
        if (RealtimeTtsCachePolicy.reusable(request.getText())) {
            CachedAudio cached = audioCache.get(cacheKey);
            if (cached != null && !cached.expired()) {
                log.info("AI 实时 TTS 命中缓存，nodeId={}，providerCode={}，voice={}，format={}，sampleRate={}，bytes={}",
                    nodeId, provider.getProviderCode(), voice, outputFormat, sampleRate, cached.audio().bytes().length);
                return cached.audio();
            }
        }

        // 使用 HashMap 而非 Map.of：WS 流式路径下 nodeId 可能为 null（不需要节点鉴权），
        // Map.of 不允许 null value，会抛 NPE 且 getMessage() 为 null。
        Map<String, Object> providerContext = new HashMap<>();
        providerContext.put("nodeId", nodeId);
        providerContext.put("format", outputFormat);
        TtsGenerateResult result = ttsProviderRegistry.get(provider.getProviderType()).generate(provider,
            new TtsGenerateRequest(request.getText(), voice, providerFormat, sampleRate, "AI_REALTIME_MRCP",
                providerContext));
        if (result == null || result.audioBytes() == null || result.audioBytes().length == 0) {
            throw new ServiceException("AI 实时 TTS 服务未返回音频内容");
        }

        byte[] audio = result.audioBytes();
        String contentType = StringUtils.isBlank(result.contentType()) ? contentType(providerFormat) : result.contentType();
        if ("pcm".equals(outputFormat)) {
            audio = toRawPcm(audio, sampleRate);
            contentType = "audio/L16;rate=" + sampleRate + ";channels=1";
        }
        RealtimeTtsAudio generated = new RealtimeTtsAudio(audio, contentType);
        if (RealtimeTtsCachePolicy.cacheable(request.getText()) && audio.length <= MAX_CACHE_PCM_BYTES) {
            putCache(cacheKey, generated);
        }
        log.info("AI 实时 TTS 生成成功，nodeId={}，providerCode={}，voice={}，format={}，sampleRate={}，bytes={}",
            nodeId, provider.getProviderCode(), voice, outputFormat, sampleRate, audio.length);
        return generated;
    }

    private AiSpeechProvider defaultRealtimeProvider() {
        AiSpeechProvider provider = providerMapper.selectOne(new LambdaQueryWrapper<AiSpeechProvider>()
            .eq(AiSpeechProvider::getEnabled, true)
            .eq(AiSpeechProvider::getStreamingTtsEnabled, true)
            .eq(AiSpeechProvider::getDefaultStreamingTts, true)
            .last("limit 1"));
        if (provider == null) {
            provider = providerMapper.selectOne(new LambdaQueryWrapper<AiSpeechProvider>()
                .eq(AiSpeechProvider::getEnabled, true)
                .eq(AiSpeechProvider::getTtsEnabled, true)
                .eq(AiSpeechProvider::getDefaultTts, true)
                .last("limit 1"));
        }
        if (provider == null) {
            throw new ServiceException("未配置默认实时 TTS 或默认 TTS 语音服务商");
        }
        if (!Boolean.TRUE.equals(provider.getTtsEnabled())) {
            throw new ServiceException("默认实时 TTS 服务商必须同时启用 TTS 能力");
        }
        ttsProviderRegistry.get(provider.getProviderType());
        return provider;
    }

    private void validateRequest(String nodeCode, String nodeToken, AiRealtimeTtsRequest request) {
        if (StringUtils.isBlank(nodeCode) || StringUtils.isBlank(nodeToken)) {
            throw new ServiceException("AI 实时 TTS 节点鉴权失败");
        }
        if (request == null || StringUtils.isBlank(request.getTenantId())) {
            throw new ServiceException("租户ID不能为空");
        }
        if (StringUtils.isBlank(request.getText())) {
            throw new ServiceException("合成文本不能为空");
        }
        if (request.getText().length() > MAX_TEXT_LENGTH) {
            throw new ServiceException("合成文本不能超过" + MAX_TEXT_LENGTH + "个字符");
        }
    }

    private String normalizeFormat(String value) {
        if (StringUtils.isBlank(value)) {
            return "pcm";
        }
        String format = value.trim().replace(".", "").toLowerCase();
        if (!"pcm".equals(format) && !"wav".equals(format)) {
            throw new ServiceException("AI 实时 TTS 只支持 pcm 或 wav 格式");
        }
        return format;
    }

    private String realtimeVoice(AiRealtimeTtsRequest request, AiSpeechProvider provider) {
        if ("CUSTOM_HTTP".equals(provider.getProviderType()) && Boolean.TRUE.equals(provider.getDefaultStreamingTts())) {
            return normalizeVoice(provider.getStreamingTtsVoice(), provider.getDefaultVoice());
        }
        return normalizeVoice(request.getVoice(), provider.getDefaultVoice());
    }

    private String normalizeVoice(String requestVoice, String providerDefaultVoice) {
        if (StringUtils.isNotBlank(requestVoice) && !"default".equalsIgnoreCase(requestVoice.trim())) {
            return requestVoice.trim();
        }
        return StringUtils.isBlank(providerDefaultVoice) ? null : providerDefaultVoice.trim();
    }

    private String contentType(String format) {
        return "wav".equals(format) ? "audio/wav" : "application/octet-stream";
    }

    private byte[] toRawPcm(byte[] audio, int expectedSampleRate) {
        if (audio.length < 44 || !startsWith(audio, 0, "RIFF") || !startsWith(audio, 8, "WAVE")) {
            return audio;
        }
        return audioNormalizer.normalize(audio, "wav", null, expectedSampleRate).bytes();
    }

    private boolean startsWith(byte[] audio, int offset, String value) {
        if (offset + value.length() > audio.length) {
            return false;
        }
        byte[] expected = value.getBytes(StandardCharsets.US_ASCII);
        for (int i = 0; i < expected.length; i++) {
            if (audio[offset + i] != expected[i]) {
                return false;
            }
        }
        return true;
    }

    private String cacheKey(String tenantId, AiSpeechProvider provider, String voice, String format, int sampleRate, String text) {
        return tenantId + ':' + provider.getId() + ':' + provider.getVersion() + ':' + voice + ':' + format + ':'
            + sampleRate + ':' + sha256(text);
    }

    private String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }

    private void putCache(String cacheKey, RealtimeTtsAudio audio) {
        if (audioCache.size() >= MAX_CACHE_ENTRIES) {
            cleanupCache(true);
        }
        audioCache.put(cacheKey, new CachedAudio(audio, Long.MAX_VALUE));
    }

    private void cleanupCache(boolean forceEvictOne) {
        long now = System.currentTimeMillis();
        String firstKey = null;
        for (Map.Entry<String, CachedAudio> entry : audioCache.entrySet()) {
            if (entry.getValue().expiresAt() <= now) {
                audioCache.remove(entry.getKey());
            } else if (firstKey == null) {
                firstKey = entry.getKey();
            }
        }
        if (forceEvictOne && audioCache.size() >= MAX_CACHE_ENTRIES && firstKey != null) {
            audioCache.remove(firstKey);
        }
    }

    public record RealtimeTtsAudio(byte[] bytes, String contentType) {
    }

    private record CachedAudio(RealtimeTtsAudio audio, long expiresAt) {
        boolean expired() {
            return expiresAt <= System.currentTimeMillis();
        }
    }
}
