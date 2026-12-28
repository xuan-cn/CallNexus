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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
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
        submit();
        verify(listener).onCompleted();
    }

    private void submit() {
        var session = new CustomHttpStreamingTtsProvider(http, audio, mapper, Runnable::run)
            .open(provider, request, listener);
        session.append("测试");
        session.commit();
        session.finish();
    }

    @Test
    void inheritsLocalEndpointAndConvertsWave() throws Exception {
        respond("/tts", "audio/wav", audio.toWave(audio.normalize(new byte[320], "pcm", 16000, 16000)));
        speak();
        assertEquals("local", mapper.readTree(body.get()).path("voice").asText());
        verify(listener).onAudio(new byte[160]);
    }

    @Test
    void playsWaveChunksBeforeTheSentenceDownloadFinishes() {
        byte[] wav = audio.toWave(audio.normalize(new byte[640], "pcm", 16000, 16000));
        var first = new CountDownLatch(1);
        doAnswer(invocation -> { first.countDown(); return null; }).when(listener).onAudio(any());
        server.createContext("/tts", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                exchange.getResponseHeaders().set("Content-Type", "audio/wav");
                exchange.sendResponseHeaders(200, 0);
                var out = exchange.getResponseBody();
                out.write(wav, 0, wav.length - 320);
                out.flush();
                if (first.await(3, TimeUnit.SECONDS)) out.write(wav, wav.length - 320, 320);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        speak();
        verify(listener).onStarted();
        var chunks = ArgumentCaptor.forClass(byte[].class);
        verify(listener, atLeast(2)).onAudio(chunks.capture());
        assertEquals(320, chunks.getAllValues().stream().mapToInt(chunk -> chunk.length).sum());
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
    void playsWaveBeforeResponseEndsAndUsesHeaderRate() {
        provider.setStreamingTtsOptionsJson("{\"pcmStream\":true,\"sourceSampleRate\":8000}");
        byte[] wav = audio.toWave(audio.normalize(new byte[640], "pcm", 16000, 16000));
        var first = new CountDownLatch(1);
        doAnswer(invocation -> { first.countDown(); return null; }).when(listener).onAudio(any());
        server.createContext("/tts", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                exchange.getResponseHeaders().set("Content-Type", "audio/wav");
                exchange.sendResponseHeaders(200, 0);
                var out = exchange.getResponseBody();
                out.write(wav, 0, wav.length - 320);
                out.flush();
                if (first.await(3, TimeUnit.SECONDS)) out.write(wav, wav.length - 320, 320);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        speak();
        verify(listener).onStarted();
        var chunks = ArgumentCaptor.forClass(byte[].class);
        verify(listener, atLeast(2)).onAudio(chunks.capture());
        assertEquals(320, chunks.getAllValues().stream().mapToInt(chunk -> chunk.length).sum());
    }

    @Test
    void detectsWaveWithUnknownDataLengthInOctetStream() {
        provider.setStreamingTtsOptionsJson("{\"pcmStream\":true}");
        byte[] wav = audio.toWave(audio.normalize(new byte[320], "pcm", 8000, 8000));
        java.util.Arrays.fill(wav, 40, 44, (byte) 0xff);
        respond("/tts", "application/octet-stream", wav);
        speak();
        verify(listener).onAudio(new byte[320]);
    }

    @Test
    void neverPlaysInvalidWaveAsRawAudio() {
        provider.setStreamingTtsOptionsJson("{\"pcmStream\":true}");
        respond("/tts", "audio/wav", new byte[100]);
        submit();
        verify(listener).onError(anyString());
        verifyNoMoreInteractions(listener);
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
    void keepsCustomHttpTextPayloadForLocalSynthesize() throws Exception {
        respond("/tts", "audio/wav", audio.toWave(audio.normalize(new byte[320], "pcm", 16000, 16000)));
        http.generate(provider, new TtsGenerateRequest("测试", "local", "wav", 8000, "AI_REALTIME_MRCP", Map.of()));
        var json = mapper.readTree(body.get());
        assertEquals("测试", json.path("text").asText());
        assertEquals("wav", json.path("format").asText());
        assertTrue(json.path("input").isMissingNode());
        assertTrue(json.path("model").isMissingNode());
    }

    @Test
    void sendsQwen3SpeechFieldsAndStreamsPcm() throws Exception {
        provider.setEndpointUrl(base + "/v1/audio/speech");
        provider.setStreamingTtsEndpointUrl(base + "/v1/audio/speech");
        provider.setStreamingTtsVoice("Uncle_Fu");
        provider.setStreamingTtsOptionsJson("{\"pcmStream\":true,\"sourceSampleRate\":24000}");
        respond("/v1/audio/speech", "audio/pcm", new byte[9600]);
        speak();
        var json = mapper.readTree(body.get());
        assertEquals("qwen3-tts", json.path("model").asText());
        assertEquals("测试", json.path("input").asText());
        assertEquals("uncle_fu", json.path("voice").asText());
        assertEquals("Chinese", json.path("language").asText());
        assertEquals("CustomVoice", json.path("task_type").asText());
        assertEquals("pcm", json.path("response_format").asText());
        assertTrue(json.path("stream").asBoolean());
        assertEquals("audio", json.path("stream_format").asText());
        assertEquals(CustomHttpTtsProvider.QWEN3_INSTRUCTIONS, json.path("instructions").asText());
        assertTrue(json.path("text").isMissingNode());
        assertTrue(json.path("sampleRate").isMissingNode());
        verify(listener).onCompleted();
    }

    @Test
    void keepsConfiguredQwen3Instructions() throws Exception {
        provider.setEndpointUrl(base + "/v1/audio/speech");
        provider.setStreamingTtsOptionsJson("{\"instructions\":\"请用平静的语气说\"}");
        respond("/v1/audio/speech", "audio/wav", audio.toWave(audio.normalize(new byte[320], "pcm", 16000, 16000)));
        http.generate(provider, new TtsGenerateRequest("测试", "serena", "wav", 8000, "AI_REALTIME_MRCP", Map.of()));
        var json = mapper.readTree(body.get());
        assertEquals("请用平静的语气说", json.path("instructions").asText());
        assertEquals("serena", json.path("voice").asText());
        assertEquals("wav", json.path("response_format").asText());
    }

    @Test
    void rejectsOffOriginAudioLink() {
        respond("/tts", "application/json", "{\"audioUrl\":\"http://localhost:12345/audio\"}".getBytes(StandardCharsets.UTF_8));
        assertThrows(ServiceException.class, () -> http.generate(provider,
            new TtsGenerateRequest("测试", "local", "wav", 8000, "AI_REALTIME_MRCP", Map.of())));
        assertNotNull(body.get());
    }
}
