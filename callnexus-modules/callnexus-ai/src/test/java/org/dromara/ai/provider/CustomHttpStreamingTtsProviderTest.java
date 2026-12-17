package org.dromara.ai.provider;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.dromara.ai.domain.AiSpeechProvider;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class CustomHttpStreamingTtsProviderTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final CustomHttpTtsProvider http = new CustomHttpTtsProvider(mapper);
    private final Pcm16AudioNormalizer audio = new Pcm16AudioNormalizer();
    private final AiSpeechProvider provider = new AiSpeechProvider();
    private final StreamingTtsListener listener = mock(StreamingTtsListener.class);
    private final StreamingTtsRequest request = new StreamingTtsRequest(null, "pcm", 8000, Map.of());
    private final AtomicReference<String> body = new AtomicReference<>();
    private HttpServer server;
    private String base;

    @BeforeEach
    void setup() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        provider.setEndpointUrl(base + "/tts");
        provider.setTtsEnabled(true);
        provider.setStreamingTtsEnabled(true);
        provider.setStreamingTtsVoice("local");
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private void respond(String path, String type, byte[] bytes) {
        server.createContext(path, exchange -> {
            try (exchange) {
                body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                exchange.getResponseHeaders().set("Content-Type", type);
                exchange.sendResponseHeaders(200, 0);
                exchange.getResponseBody().write(bytes);
            }
        });
    }

    private void speak() {
        var session = new CustomHttpStreamingTtsProvider(http, audio, mapper, Runnable::run)
            .open(provider, request, listener);
        session.append("测试");
        session.commit();
        session.finish();
        verify(listener).onCompleted();
    }

    @Test
    void inheritsLocalEndpointAndConvertsWave() throws Exception {
        respond("/tts", "audio/wav", audio.toWave(audio.normalize(new byte[320], "pcm", 16000, 16000)));
        speak();
        assertEquals("local", mapper.readTree(body.get()).path("voice").asText());
        verify(listener).onAudio(new byte[160]);
    }

    @Test
    void streamsFromOverrideAndResamples() throws Exception {
        provider.setStreamingTtsEndpointUrl(base + "/pcm");
        provider.setStreamingTtsOptionsJson("{\"pcmStream\":true,\"sourceSampleRate\":16000}");
        respond("/pcm", "audio/pcm", new byte[12800]);
        speak();
        var json = mapper.readTree(body.get());
        assertTrue(json.path("stream").asBoolean());
        assertEquals(16000, json.path("sampleRate").asInt());
        var chunks = ArgumentCaptor.forClass(byte[].class);
        verify(listener, atLeast(2)).onAudio(chunks.capture());
        assertEquals(6400, chunks.getAllValues().stream().mapToInt(chunk -> chunk.length).sum());
    }

    @Test
    void cancelledQueuedTaskDoesNotCallServer() {
        respond("/tts", "audio/wav", new byte[0]);
        var queued = new AtomicReference<Runnable>();
        var session = new CustomHttpStreamingTtsProvider(http, audio, mapper, queued::set)
            .open(provider, request, listener);
        session.append("测试");
        session.finish();
        session.close();
        queued.get().run();
        assertNull(body.get());
        verifyNoInteractions(listener);
    }

    @Test
    void rejectsOffOriginAudioLink() {
        respond("/tts", "application/json", "{\"audioUrl\":\"http://localhost:12345/audio\"}".getBytes(StandardCharsets.UTF_8));
        assertThrows(ServiceException.class, () -> http.generate(provider,
            new TtsGenerateRequest("测试", "local", "wav", 8000, "AI_REALTIME_MRCP", Map.of())));
        assertNotNull(body.get());
    }
}
