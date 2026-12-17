package org.dromara.ai.provider;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.dromara.ai.domain.AiSpeechProvider;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.StringUtils;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
@RequiredArgsConstructor
public class FunAsrStreamingProvider implements StreamingAsrProvider {
    private final ObjectMapper mapper;
    private final HttpClient client = HttpClient.newHttpClient();

    @Override
    public String providerType() { return "FUNASR"; }

    public static String endpoint(AiSpeechProvider provider) {
        // Older HTTP-only configurations have no dedicated realtime URL.
        return StringUtils.blankToDefault(provider.getStreamingAsrEndpointUrl(), provider.getRecordingAsrEndpointUrl());
    }

    public static boolean sentenceMode(AiSpeechProvider provider) {
        return provider != null && "FUNASR".equalsIgnoreCase(provider.getProviderType())
            && StringUtils.startsWithIgnoreCase(endpoint(provider), "http");
    }

    public static URI validateAddress(String address, boolean realtime) {
        try {
            URI uri = URI.create(StringUtils.trimToEmpty(address));
            if (uri.getHost() != null && uri.getFragment() == null && uri.getUserInfo() == null
                && ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme())
                || realtime && ("ws".equalsIgnoreCase(uri.getScheme()) || "wss".equalsIgnoreCase(uri.getScheme())))) {
                return uri;
            }
        } catch (IllegalArgumentException ignored) {
            // Do not include credentials or query parameters in validation errors.
        }
        throw new ServiceException(realtime ? "请填写 FunASR 实时 WS/WSS 或 UniMRCP 整句 HTTP/HTTPS 地址"
            : "FunASR 录音识别必须填写 HTTP/HTTPS 地址，仅使用 WebSocket 时请关闭录音识别");
    }

    @Override
    public StreamingAsrSession open(AiSpeechProvider provider, StreamingAsrRequest request, StreamingAsrListener listener) {
        URI uri = validateAddress(endpoint(provider), true);
        if (sentenceMode(provider)) throw new ServiceException("连续音频识别需要 FunASR WebSocket，HTTP 仅支持 UniMRCP 整句识别");
        int rate = request.sampleRate() == null ? 16000 : request.sampleRate();
        if (!"pcm".equalsIgnoreCase(request.format()) || rate != 8000 && rate != 16000) {
            throw new ServiceException("FunASR 流式识别需要 8kHz 或 16kHz PCM");
        }
        int timeout = provider.getTimeoutSeconds() == null ? 5 : Math.min(10, Math.max(1, provider.getTimeoutSeconds()));
        var builder = client.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(timeout)).subprotocols("binary");
        if (StringUtils.isNotBlank(provider.getAuthToken()) && !"NONE".equalsIgnoreCase(provider.getAuthType())) {
            if ("HEADER".equalsIgnoreCase(provider.getAuthType())) builder.header(provider.getAuthHeaderName(), provider.getAuthToken());
            else builder.header("Authorization", "Bearer " + provider.getAuthToken());
        }
        var session = new Session(mapper, listener, request.metadata() != null && Boolean.TRUE.equals(request.metadata().get("mrcpStreamingTurn")));
        try {
            String init = mapper.writeValueAsString(Map.of("mode", "2pass", "chunk_size", List.of(5, 10, 5),
                "chunk_interval", 10, "audio_fs", rate, "wav_name", "callnexus", "wav_format", "pcm",
                "is_speaking", true, "itn", !Boolean.FALSE.equals(provider.getAsrEnableItn())));
            session.socket = builder.buildAsync(uri, session).orTimeout(timeout, TimeUnit.SECONDS).join();
            session.socket.sendText(init, true).orTimeout(timeout, TimeUnit.SECONDS).join();
            return session;
        } catch (Exception e) {
            session.close();
            throw new ServiceException("FunASR WebSocket 连接或初始化失败，请检查实时接口和鉴权");
        }
    }

    @RequiredArgsConstructor
    static class Session implements StreamingAsrSession, WebSocket.Listener {
        private final ObjectMapper mapper;
        private final StreamingAsrListener listener;
        private final boolean singleTurn;
        private final AtomicBoolean done = new AtomicBoolean();
        private final StringBuilder frame = new StringBuilder();
        private final List<AsrSegment> segments = new ArrayList<>();
        private volatile boolean finishing;
        private WebSocket socket;
        private int index;

        @Override
        public void onOpen(WebSocket ws) {
            socket = ws;
            ws.request(1);
        }

        @Override
        public void send(byte[] pcm) {
            if (done.get() || finishing) throw new ServiceException("FunASR 会话已结束");
            socket.sendBinary(ByteBuffer.wrap(pcm), true).orTimeout(5, TimeUnit.SECONDS).join();
        }

        @Override
        public void finish() {
            if (done.get() || finishing) return;
            finishing = true;
            socket.sendText("{\"is_speaking\":false}", true).orTimeout(5, TimeUnit.SECONDS).join();
        }

        @Override
        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            try {
                if (frame.length() + data.length() > 1024 * 1024) throw new IllegalArgumentException();
                frame.append(data);
                if (last) {
                    accept(frame.toString());
                    frame.setLength(0);
                }
                ws.request(1);
            } catch (Exception e) {
                fail("FunASR 返回的识别消息无效");
            }
            return CompletableFuture.completedFuture(null);
        }

        void accept(String json) throws java.io.IOException {
            if (done.get()) return;
            var message = mapper.readTree(json);
            if (message.hasNonNull("error")) {
                fail("FunASR 服务返回错误");
                return;
            }
            String mode = message.path("mode").asText();
            boolean corrected = "2pass-offline".equals(mode) || "offline".equals(mode);
            String text = message.path("text").asText("");
            // Online hypotheses overlap the corrected text. Only the latter belongs in the transcript.
            if (!text.isBlank()) {
                var segment = new AsrSegment(index, null, null, text, null, corrected);
                if (corrected) {
                    index++;
                    if (singleTurn) segments.add(segment);
                }
                listener.onResult(segment);
            }
            if (corrected && finishing && message.path("is_final").asBoolean()) complete();
        }

        private void complete() {
            if (done.compareAndSet(false, true)) {
                String text = String.join("", segments.stream().map(AsrSegment::text).toList());
                listener.onCompleted(new AsrTranscribeResult(text, List.copyOf(segments)));
            }
        }

        @Override
        public CompletionStage<?> onClose(WebSocket ws, int code, String reason) {
            if (finishing && code == WebSocket.NORMAL_CLOSURE && !segments.isEmpty()) complete();
            else fail("FunASR WebSocket 在最终结果前断开");
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void onError(WebSocket ws, Throwable error) { fail("FunASR WebSocket 通信失败"); }

        private void fail(String message) {
            if (done.compareAndSet(false, true)) listener.onError(message);
        }

        @Override
        public void close() {
            done.set(true);
            if (socket != null) socket.abort();
        }
    }
}
