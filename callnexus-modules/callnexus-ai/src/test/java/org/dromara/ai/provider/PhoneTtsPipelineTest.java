package org.dromara.ai.provider;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.dromara.ai.config.AiKnowledgeProperties;
import org.dromara.ai.config.AiRealtimeExecutorConfiguration;
import org.dromara.ai.config.RealtimePool;
import org.dromara.ai.domain.AiSpeechProvider;
import org.dromara.ai.service.PhoneTurnMetrics;
import org.dromara.ai.service.SentenceSegmenter;
import org.junit.jupiter.api.*;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

import static org.junit.jupiter.api.Assertions.*;

@Tag("dev")
class PhoneTtsPipelineTest {
    private static final String FIRST = "饮用水需符合国家卫生标准，";
    private static final String SECOND = "通常经过净化处理并通过供水管道输送，";
    private static final String LAST = "具体检测结果请以公布信息为准。";
    private static final String LONG = FIRST + SECOND + LAST;
    private final ObjectMapper mapper = new ObjectMapper();
    private final AiSpeechProvider provider = new AiSpeechProvider();
    private final List<String> inputs = new CopyOnWriteArrayList<>();
    private final CountDownLatch blocked = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);
    private final AtomicInteger completed = new AtomicInteger();
    private final AtomicInteger errors = new AtomicInteger();
    private final AtomicInteger starts = new AtomicInteger();
    private final List<Byte> pcm = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private volatile boolean failSecond;
    private volatile boolean blockSecond;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 64);
        server.createContext("/speak", exchange -> {
            try (exchange) {
                var body = mapper.readTree(exchange.getRequestBody());
                String text = body.path("input").asText(body.path("text").asText());
                inputs.add(text);
                if (SECOND.equals(text) && failSecond) {
                    exchange.sendResponseHeaders(503, -1);
                    return;
                }
                exchange.getResponseHeaders().set("Content-Type", "audio/pcm");
                exchange.sendResponseHeaders(200, 0);
                if (SECOND.equals(text) && blockSecond) {
                    exchange.getResponseBody().flush();
                    blocked.countDown();
                    release.await(5, TimeUnit.SECONDS);
                }
                byte sample = (byte) (FIRST.equals(text) ? 1 : SECOND.equals(text) ? 2 : 3);
                exchange.getResponseBody().write(new byte[]{sample, 0, sample, 0});
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        provider.setEndpointUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/speak");
        provider.setStreamingTtsOptionsJson("{\"pcmStream\":true}");
        provider.setStreamingTtsEnabled(true);
        provider.setTtsEnabled(true);
    }

    @AfterEach void stop() {
        release.countDown();
        server.stop(0);
    }

    private PhoneTurnMetrics trace(int id) {
        long now = System.nanoTime();
        var metrics = new PhoneTurnMetrics("tenant", "leg" + id, "call", 1L, "turn-1", id, now, now);
        metrics.allowEarly();
        return metrics;
    }

    private StreamingTtsSession run(Executor executor, String text, CountDownLatch terminal) {
        var engine = new CustomHttpStreamingTtsProvider(new CustomHttpTtsProvider(mapper),
            new Pcm16AudioNormalizer(), mapper, executor);
        var session = engine.open(provider, new StreamingTtsRequest("voice", "pcm", 8000, Map.of()),
            new StreamingTtsListener() {
                public void onStarted() { starts.incrementAndGet(); }
                public void onAudio(byte[] bytes) { pcm.add(bytes[0]); }
                public void onCompleted() { completed.incrementAndGet(); terminal.countDown(); }
                public void onError(String message) { errors.incrementAndGet(); terminal.countDown(); }
            });
        session.append(text);
        session.commit();
        session.finish();
        return session;
    }

    @Test void splitOnlyAtSafePauses() {
        assertEquals(List.of(FIRST, SECOND, LAST), SentenceSegmenter.splitApprovedReply(LONG));
        for (String text : List.of("您好。", "没有任何合适的自然停顿时即使整句话很长也不应该机械截断。",
            FIRST + "请核实户号00123456，金额为12.83元。", FIRST + "联系电话是13900000000。",
            FIRST + "地址为东区西街一号楼，日期为2026年12月。",
            "如果当前水质仍然异常，请联系我们进一步核实。")) {
            assertEquals(List.of(text), SentenceSegmenter.splitApprovedReply(text));
        }
    }

    @Test void oneStartAndOneCompletionForThreePosts() {
        trace(1).scoped(() -> run(Runnable::run, LONG, new CountDownLatch(1)));
        assertEquals(List.of(FIRST, SECOND, LAST), inputs);
        assertEquals(List.of((byte) 1, (byte) 2, (byte) 3), pcm);
        assertEquals(1, starts.get());
        assertEquals(1, completed.get());
        assertEquals(0, errors.get());
        assertNull(PhoneTurnMetrics.current());
    }

    @Test void ordinaryCallsStillSendOnePost() {
        run(Runnable::run, LONG, new CountDownLatch(1));
        assertEquals(List.of(LONG), inputs);
    }

    @Test void laterFailureDoesNotReplay() {
        failSecond = true;
        trace(2).scoped(() -> run(Runnable::run, LONG, new CountDownLatch(1)));
        assertEquals(List.of(FIRST, SECOND), inputs);
        assertEquals(List.of((byte) 1), pcm);
        assertEquals(1, errors.get());
        assertEquals(0, completed.get());
    }

    @Test void hangupCancelsInFlightPrefetch() throws Exception {
        blockSecond = true;
        var executor = Executors.newSingleThreadExecutor();
        var ref = new AtomicReference<StreamingTtsSession>();
        try {
            trace(3).scoped(() -> ref.set(run(executor, LONG, new CountDownLatch(1))));
            assertTrue(blocked.await(5, TimeUnit.SECONDS));
            assertEquals(List.of((byte) 1), pcm);
            ref.get().close();
            executor.shutdown();
            assertTrue(executor.awaitTermination(3, TimeUnit.SECONDS));
            assertEquals(List.of(FIRST, SECOND), inputs);
            assertEquals(1, pcm.size());
            assertEquals(0, completed.get() + errors.get());
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test void invalidGenerationCannotSpeakOrRemoveReplacement() {
        var queued = new AtomicReference<Runnable>();
        var old = trace(4);
        var next = trace(4);
        old.register();
        old.scoped(() -> run(queued::set, LONG, new CountDownLatch(1)));
        next.register();
        old.finish("INTERRUPTED");
        assertSame(next, PhoneTurnMetrics.find("tenant", "leg4", "turn-1"));
        queued.get().run();
        assertTrue(inputs.isEmpty());
        next.finish("ENDED");
        assertNull(PhoneTurnMetrics.find("tenant", "leg4", "turn-1"));
    }

    @Test void thirtyConsumersCanWaitForIndependentHttpPool() throws Exception {
        var config = new AiRealtimeExecutorConfiguration();
        var p = new AiKnowledgeProperties();
        p.setTtsHttpThreads(4);
        RealtimePool consumers = config.consumers(p);
        RealtimePool http = config.synthesis(p);
        consumers.initialize();
        http.initialize();
        var barrier = new CyclicBarrier(30);
        var futures = new java.util.ArrayList<Future<Boolean>>();
        try {
            for (int i = 0; i < 30; i++) {
                futures.add(consumers.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    var done = new CountDownLatch(1);
                    run(http, "您好。", done);
                    return done.await(15, TimeUnit.SECONDS);
                }));
            }
            for (var f : futures) assertTrue(f.get(30, TimeUnit.SECONDS));
            assertEquals(30, completed.get());
            assertEquals(30, inputs.size());
            assertEquals(0, errors.get());
        } finally {
            consumers.shutdown();
            http.shutdown();
        }
    }

    @Test void saturationNeverRunsOnCaller() throws Exception {
        var pool = new RealtimePool("saturated", 1, 1);
        pool.initialize();
        try {
            pool.execute(() -> {
                blocked.countDown();
                try { release.await(5, TimeUnit.SECONDS); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            });
            assertTrue(blocked.await(3, TimeUnit.SECONDS));
            pool.execute(() -> {});
            assertThrows(RejectedExecutionException.class, () -> pool.execute(() -> fail("CallerRuns")));
        } finally {
            release.countDown();
            pool.shutdown();
        }
    }
}
