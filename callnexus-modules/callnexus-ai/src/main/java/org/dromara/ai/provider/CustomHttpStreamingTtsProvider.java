package org.dromara.ai.provider;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.dromara.ai.domain.AiSpeechProvider;
import org.dromara.ai.service.PhoneTurnMetrics;
import org.dromara.ai.service.SentenceSegmenter;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.StringUtils;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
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
                                          ObjectMapper mapper, @Qualifier("aiTtsHttpExecutor") Executor executor) {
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
        private final PhoneTurnMetrics metrics = PhoneTurnMetrics.current();
        private boolean audioStarted;

        @Override public void finish() {
            if (metrics != null) metrics.mark("ttsQueued");
            executor.execute(task);
        }

        private boolean cancelled() {
            return closed.get() || (metrics != null && !metrics.active());
        }

        private void startAudio() {
            if (audioStarted) return;
            audioStarted = true;
            if (metrics != null) metrics.mark("httpFirstAudio");
            listener.onStarted();
        }

        private void synthesize() {
            try {
                if (cancelled()) return;
                var parts = metrics != null && metrics.early()
                    ? SentenceSegmenter.splitApprovedReply(text.toString()) : java.util.List.of(text.toString());
                // One worker per SPEAK, no nested submission. The plugin plays prior PCM during the next POST.
                for (String part : parts) {
                    if (cancelled()) return;
                    if (metrics != null) {
                        metrics.segment();
                        metrics.mark("ttsHttpStart");
                    }
                    var request = new TtsGenerateRequest(part, voice, pcm ? "pcm" : "wav",
                        pcm ? source : rate, "AI_REALTIME_MRCP", Map.of("format", "pcm"));
                    log.info("AI MRCP TTS 路由，providerCode={}，type=CUSTOM_HTTP，mode={}，sampleRate={}",
                        provider.getProviderCode(), pcm ? "PCM_STREAM" : "WAV_STREAM", rate);
                    if (pcm) {
                        streamPcm(request);
                    } else {
                        try {
                            streamPcm(request);
                        } catch (Exception streamError) {
                            if (audioStarted || cancelled()) throw streamError;
                            log.info("AI MRCP TTS 流式整句失败，回退整段 WAV，providerCode={}，errorType={}",
                                provider.getProviderCode(), streamError.getClass().getSimpleName());
                            var result = http.generate(provider, request);
                            byte[] bytes = normalizer.normalize(result.audioBytes(), "wav", null, rate).bytes();
                            if (bytes.length == 0) throw new ServiceException("本地合成返回空音频");
                            if (cancelled()) return;
                            startAudio();
                            if (!cancelled()) listener.onAudio(bytes);
                        }
                    }
                }
                if (cancelled()) return;
                if (closed.compareAndSet(false, true)) listener.onCompleted();
            } catch (Exception e) {
                if (closed.compareAndSet(false, true)) {
                    log.warn("通用 HTTP 实时合成失败，providerCode={}，errorType={}", provider.getProviderCode(), e.getClass().getSimpleName());
                    listener.onError("通用 HTTP 实时合成失败，请检查地址、音频格式和采样率");
                }
            }
        }

        private void streamPcm(TtsGenerateRequest request) throws IOException, InterruptedException {
            long start = System.nanoTime();
            var result = http.stream(http.buildRequest(provider, request, true));
            try (var input = new DataInputStream(new BufferedInputStream(result.body()))) {
                response = input;
                if (cancelled()) return;
                String type = result.headers().firstValue("Content-Type").orElse("application/octet-stream").split(";", 2)[0].trim();
                boolean wave = type.matches("(?i)audio/(x-)?wave?");
                if (result.statusCode() / 100 != 2 || !wave && !type.matches("(?i)audio/(x-)?(pcm|l16)|application/octet-stream")) {
                    log.warn("HTTP TTS 响应不兼容，status={}，type={}", result.statusCode(), type);
                    throw new ServiceException("本地合成未返回 PCM 音频");
                }
                input.mark(4);
                boolean riff = java.util.Arrays.equals(input.readNBytes(4), new byte[]{'R','I','F','F'});
                if (wave && !riff) throw new ServiceException("WAV 文件头无效");
                if (!riff) input.reset();
                var format = riff ? readWaveHeader(input) : new AudioStreamFormat(source, Long.MAX_VALUE);
                var resampler = new StreamingPcm16Resampler(format.rate(), rate);
                byte[] buffer = new byte[4096];
                long total = 0;
                boolean started = false;
                while (total < format.size() && !cancelled()) {
                    int read = input.read(buffer, 0, (int) Math.min(buffer.length, format.size() - total));
                    if (read == -1) break;
                    if (cancelled()) return;
                    total += read;
                    byte[] audio = resampler.accept(buffer, read);
                    if (audio.length == 0) continue;
                    if (!started) {
                        started = true;
                        log.info("HTTP TTS 首块音频，format={}，sourceRate={}，targetRate={}，firstAudioMs={}",
                            riff ? "WAV" : "PCM", format.rate(), rate, (System.nanoTime() - start) / 1_000_000);
                        startAudio();
                    }
                    if (!cancelled()) listener.onAudio(audio);
                }
                if (!started || (total & 1) != 0 || format.size() != Long.MAX_VALUE && total != format.size()) {
                    throw new ServiceException("PCM16 音频为空或不完整");
                }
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

    private record AudioStreamFormat(int rate, long size) {}

    // RIFF has already been consumed. Limit metadata reads and never buffer the data chunk.
    private static AudioStreamFormat readWaveHeader(DataInputStream input) throws IOException {
        input.skipNBytes(4);
        if (input.readInt() != 0x57415645) throw new IOException("Expected WAVE");
        int rate = 0;
        long remaining = 65536;
        while (remaining >= 8) {
            int id = input.readInt();
            long size = Integer.toUnsignedLong(Integer.reverseBytes(input.readInt()));
            if (id == 0x64617461) { // data
                if (rate == 0) throw new IOException("Missing WAV format");
                // Streaming encoders may not know the final length when emitting the header.
                if (size == 0 || size == 0xffffffffL) size = Long.MAX_VALUE;
                else if ((size & 1) != 0) throw new IOException("Odd PCM16 data size");
                return new AudioStreamFormat(rate, size);
            }
            long skip = size + (size & 1);
            remaining -= 8 + skip;
            if (remaining < 0) break;
            if (id == 0x666d7420) { // fmt
                if (size < 16 || input.readInt() != 0x01000100) throw new IOException("Expected mono PCM");
                rate = Integer.reverseBytes(input.readInt());
                input.skipNBytes(4);
                if (rate < 8000 || rate > 48000 || input.readInt() != 0x02001000) {
                    throw new IOException("Expected PCM16 at 8-48 kHz");
                }
                skip -= 16;
            }
            input.skipNBytes(skip);
        }
        throw new IOException("WAV header too large");
    }
}
