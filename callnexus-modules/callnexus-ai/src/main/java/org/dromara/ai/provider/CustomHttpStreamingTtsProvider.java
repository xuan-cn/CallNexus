package org.dromara.ai.provider;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.dromara.ai.domain.AiSpeechProvider;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.StringUtils;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
@Slf4j
public class CustomHttpStreamingTtsProvider implements StreamingTtsProvider {
    private final CustomHttpTtsProvider http;
    private final Pcm16AudioNormalizer normalizer;
    private final ObjectMapper mapper;
    private final Executor executor;

    public CustomHttpStreamingTtsProvider(CustomHttpTtsProvider http, Pcm16AudioNormalizer normalizer,
                                          ObjectMapper mapper, @Qualifier("aiRealtimeExecutor") Executor executor) {
        this.http = http;
        this.normalizer = normalizer;
        this.mapper = mapper;
        this.executor = executor;
    }

    @Override
    public String providerType() { return "CUSTOM_HTTP"; }

    public static String endpoint(AiSpeechProvider provider) {
        return StringUtils.blankToDefault(provider.getStreamingTtsEndpointUrl(), provider.getEndpointUrl());
    }

    public static void validate(AiSpeechProvider provider) {
        CustomHttpTtsProvider.validateEndpoint(provider.getEndpointUrl());
        if (Boolean.TRUE.equals(provider.getStreamingTtsEnabled())) {
            if (!Boolean.TRUE.equals(provider.getTtsEnabled())) throw new ServiceException("通用 HTTP 实时合成需要同时启用普通合成作为回退");
            CustomHttpTtsProvider.validateEndpoint(endpoint(provider));
        }
    }

    @Override
    public StreamingTtsSession open(AiSpeechProvider provider, StreamingTtsRequest request, StreamingTtsListener listener) {
        validate(provider);
        var target = new AiSpeechProvider();
        BeanUtils.copyProperties(provider, target);
        target.setEndpointUrl(endpoint(provider));
        int rate = request.sampleRate() == null ? 8000 : request.sampleRate();
        var voice = StringUtils.blankToDefault(provider.getStreamingTtsVoice(), provider.getDefaultVoice());
        if (StringUtils.isNotBlank(request.voice()) && !"default".equalsIgnoreCase(request.voice())) voice = request.voice();
        boolean pcm = false;
        int source = rate;
        if (StringUtils.isNotBlank(provider.getStreamingTtsOptionsJson())) {
            try {
                var options = mapper.readTree(provider.getStreamingTtsOptionsJson());
                pcm = options.path("pcmStream").asBoolean(false);
                source = options.path("sourceSampleRate").asInt(rate);
            } catch (IOException e) {
                throw new ServiceException("通用 HTTP 实时合成参数无效");
            }
        }
        if (rate < 8000 || rate > 48000 || source < 8000 || source > 48000) throw new ServiceException("TTS 采样率应为 8000 到 48000 Hz");
        return new Session(target, listener, voice, rate, pcm, source);
    }

    private final class Session implements StreamingTtsSession {
        private final AiSpeechProvider provider;
        private final StreamingTtsListener listener;
        private final String voice;
        private final int rate;
        private final boolean pcm;
        private final int source;
        private final StringBuilder text = new StringBuilder();
        private final AtomicBoolean closed = new AtomicBoolean();
        private final FutureTask<Void> task = new FutureTask<>(this::synthesize, null);
        private volatile InputStream response;

        Session(AiSpeechProvider provider, StreamingTtsListener listener, String voice, int rate, boolean pcm, int source) {
            this.provider = provider;
            this.listener = listener;
            this.voice = voice;
            this.rate = rate;
            this.pcm = pcm;
            this.source = source;
        }

        @Override public void append(String value) { if (value != null) text.append(value); }
        @Override public void commit() { /* One request per completed speech segment. */ }
        @Override public void finish() { executor.execute(task); }

        private void synthesize() {
            try {
                var request = new TtsGenerateRequest(text.toString(), voice, pcm ? "pcm" : "wav",
                    pcm ? source : rate, "AI_REALTIME_MRCP", Map.of("format", "pcm"));
                log.info("AI MRCP TTS 路由，providerCode={}，type=CUSTOM_HTTP，mode={}，sampleRate={}",
                    provider.getProviderCode(), pcm ? "PCM_STREAM" : "WAV_SENTENCE", rate);
                if (pcm) {
                    streamPcm(request);
                } else {
                    var result = http.generate(provider, request);
                    byte[] bytes = normalizer.normalize(result.audioBytes(), "wav", null, rate).bytes();
                    if (bytes.length == 0) throw new ServiceException("本地合成返回空音频");
                    if (closed.get()) return;
                    listener.onStarted();
                    if (!closed.get()) listener.onAudio(bytes);
                }
                if (closed.compareAndSet(false, true)) listener.onCompleted();
            } catch (Exception e) {
                if (closed.compareAndSet(false, true)) {
                    log.warn("通用 HTTP 实时合成失败，providerCode={}，errorType={}", provider.getProviderCode(), e.getClass().getSimpleName());
                    listener.onError("通用 HTTP 实时合成失败，请检查地址、音频格式和采样率");
                }
            }
        }

        private void streamPcm(TtsGenerateRequest request) throws IOException, InterruptedException {
            var result = http.stream(http.buildRequest(provider, request, true));
            try (var input = result.body()) {
                response = input;
                if (closed.get()) return;
                String type = result.headers().firstValue("Content-Type").orElse("application/octet-stream");
                if (result.statusCode() / 100 != 2 || !type.matches("(?i)(audio/(x-)?(pcm|l16)|application/octet-stream)(;.*)?")) {
                    throw new ServiceException("本地合成未返回 PCM 音频");
                }
                var resampler = new StreamingPcm16Resampler(source, rate);
                byte[] buffer = new byte[4096];
                int read = input.readNBytes(buffer, 0, 4);
                if (read < 2 || buffer[0] == 'R' && buffer[1] == 'I' && buffer[2] == 'F' && buffer[3] == 'F') {
                    throw new ServiceException("请关闭 PCM 流式并使用 WAV 模式");
                }
                listener.onStarted();
                long total = 0;
                do {
                    if (closed.get()) return;
                    total += read;
                    byte[] audio = resampler.accept(buffer, read);
                    if (audio.length != 0 && !closed.get()) listener.onAudio(audio);
                } while (!closed.get() && (read = input.read(buffer)) != -1);
                if ((total & 1) != 0) throw new ServiceException("PCM16 样本不完整");
            } finally {
                response = null;
            }
        }

        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) return;
            task.cancel(true);
            InputStream input = response;
            if (input != null) {
                try {
                    input.close();
                } catch (IOException ignored) {
                    // The HTTP exchange may already have been cancelled.
                }
            }
        }
    }
}
