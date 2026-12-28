package org.dromara.ai.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@Tag("dev")
class PhoneTurnMetricsTest {
    @Test
    void separatesEmptyCandidatesFromBelowThresholdWithoutLoggingContent() {
        long start = System.nanoTime();
        var trace = new PhoneTurnMetrics("test", "leg", "call", 1L, "kb", 1, start, start);
        try {
            trace.scoped(() -> {
                PhoneTurnMetrics.count("faqCandidates", 0);
                PhoneTurnMetrics.count("documentCandidates", 2);
                PhoneTurnMetrics.retrieval("MODEL", "BELOW_THRESHOLD", 0, null, 0.9, 0.6, 0.8);
            });
            var fields = trace.snapshot();
            assertEquals(0, fields.get("faqCandidates"));
            assertFalse(fields.containsKey("faqBest"));
            assertEquals(2, fields.get("documentCandidates"));
            assertEquals(0.6, fields.get("documentBest"));
            assertEquals(0.8, fields.get("documentThreshold"));
            assertEquals("BELOW_THRESHOLD", fields.get("knowledgeReason"));
            assertEquals(0, fields.get("knowledgeHits"));
        } finally {
            trace.finish("END");
        }
    }

    @Test
    void nonStreamingBodyIsNotFirstTokenAndCountsAreProviderReported() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                byte[] data = """
                    {"usage":{"prompt_tokens":100,"completion_tokens":16,"prompt_tokens_details":{"cached_tokens":42}}}
                    """.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, data.length);
                exchange.getResponseBody().write(data);
            }
        });
        server.start();
        long start = System.nanoTime();
        var trace = new PhoneTurnMetrics("t", "leg", "call", 3L, "1", 1, start, start);
        try {
            trace.scoped(() -> assertDoesNotThrow(() -> {
                var attempt = PhoneTurnMetrics.attempt(Map.of("stream", false,
                    "chat_template_kwargs", Map.of("enable_thinking", false)));
                var req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getAddress().getPort()))
                    .timeout(Duration.ofSeconds(5)).POST(HttpRequest.BodyPublishers.noBody()).build();
                var response = attempt.send(HttpClient.newHttpClient(), req, HttpResponse.BodyHandlers.ofString());
                attempt.usage(new ObjectMapper().readTree(response.body()));
            }));
            assertNull(PhoneTurnMetrics.current());
            var fields = trace.snapshot();
            assertEquals("NA", fields.get("model1.firstContentUs"));
            assertEquals(false, fields.get("model1.thinkingRequested"));
            assertEquals(100L, fields.get("model1.inputTokens"));
            assertEquals(16L, fields.get("model1.outputTokens"));
            assertEquals(42L, fields.get("model1.cachedTokens"));
            assertTrue((long) fields.get("model1.firstBodyByteUs") <= (long) fields.get("model1.bodyDoneUs"));
        } finally {
            trace.finish("END");
            server.stop(0);
        }
    }

    @Test
    void hangupCancelsOnlyPendingExchange() throws Exception {
        long start = System.nanoTime();
        var trace = new PhoneTurnMetrics("t", "leg", "call", 1L, "1", 1, start, start);
        var client = org.mockito.Mockito.mock(HttpClient.class);
        var pending = new CompletableFuture<HttpResponse<String>>();
        var started = new CountDownLatch(1);
        var request = HttpRequest.newBuilder(URI.create("http://localhost/")).build();
        org.mockito.Mockito.when(client.sendAsync(org.mockito.ArgumentMatchers.eq(request),
            org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<String>>any())).thenAnswer(invocation -> {
                started.countDown();
                return pending;
            });
        var task = CompletableFuture.runAsync(() -> trace.scoped(() -> {
            var attempt = PhoneTurnMetrics.attempt(Map.of());
            assertThrows(java.util.concurrent.CancellationException.class,
                () -> attempt.send(client, request, HttpResponse.BodyHandlers.ofString()));
        }));
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS));
            trace.finish("HANGUP");
            task.get(3, TimeUnit.SECONDS);
            assertTrue(pending.isCancelled());
        } finally {
            pending.cancel(true);
        }
    }
}
