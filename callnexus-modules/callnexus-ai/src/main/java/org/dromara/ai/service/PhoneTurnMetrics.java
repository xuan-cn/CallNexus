package org.dromara.ai.service;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** Numeric metadata only. Offsets use one monotonic JVM clock, never socket or RTP timestamps. */
@Slf4j
public final class PhoneTurnMetrics {
    private record Key(String tenant, String leg, String turn) {}
    private static final Map<Key, PhoneTurnMetrics> ACTIVE = new ConcurrentHashMap<>();
    private static final ThreadLocal<PhoneTurnMetrics> CURRENT = new ThreadLocal<>();
    private final String requestId = UUID.randomUUID().toString();
    private final Key key;
    private final String call;
    private final Long session;
    private final long generation;
    private final long origin;
    private final Map<String, Object> fields = new ConcurrentHashMap<>();
    private final AtomicBoolean ended = new AtomicBoolean();
    private final AtomicInteger requests = new AtomicInteger();
    private final AtomicInteger retries = new AtomicInteger();
    private final AtomicInteger segments = new AtomicInteger();
    private final AtomicReference<CompletableFuture<?>> inFlight = new AtomicReference<>();
    private final AtomicReference<java.util.stream.Stream<String>> lines = new AtomicReference<>();
    Map<String, Object> snapshot() { return Map.copyOf(fields); }

    private volatile boolean early;
    // Use the same turn/generation lifetime as the SSE connection; never serialize preview data.
    private final AtomicReference<GuidedSpeechPreview> preview = new AtomicReference<>();

    void prepareSpeechPreview(GuidedSpeechPreview value) {
        preview.set(value);
        if (!active()) discardSpeechPreview();
    }

    public boolean hasSpeechPreview() { return active() && preview.get() != null; }

    public void previewSpeech(String text) {
        var value = preview.get();
        if (value != null && active()) value.start(text);
    }

    void approveSpeechPreview(String reply) {
        var value = preview.get();
        if (value != null && !value.approve(reply)) discardSpeechPreview();
    }

    public void discardSpeechPreview() {
        var value = preview.getAndSet(null);
        if (value != null) value.discard();
    }

    public AiRealtimeTtsInternalService.StreamingExecution claimSpeechPreview(
        org.dromara.ai.domain.request.AiRealtimeTtsRequest request, org.dromara.ai.provider.StreamingTtsListener listener) {
        var value = preview.getAndSet(null);
        if (value == null) return null;
        boolean claimed = false;
        try {
            var execution = value.claim(request, listener);
            claimed = execution != null;
            return execution;
        } finally {
            if (!claimed) value.discard();
        }
    }

    public PhoneTurnMetrics(String tenant, String leg, String call, Long session, String turn,
                            long generation, long origin, long started) {
        this.key = new Key(tenant, leg, turn);
        this.call = call;
        this.session = session;
        this.generation = generation;
        this.origin = origin;
        at("businessStart", started);
    }

    public void register() { ACTIVE.put(key, this); }

    public static PhoneTurnMetrics find(String tenant, String leg, String turn) {
        return ACTIVE.get(new Key(tenant, leg, turn));
    }

    public static PhoneTurnMetrics current() { return CURRENT.get(); }

    public void scoped(Runnable action) {
        PhoneTurnMetrics previous = CURRENT.get();
        CURRENT.set(this);
        try {
            action.run();
        } finally {
            if (previous == null) CURRENT.remove();
            else CURRENT.set(previous);
        }
    }

    public boolean matches(String turn, long gen) {
        return generation == gen && key.turn.equals(turn) && !ended.get();
    }

    public boolean active() { return !ended.get(); }
    public void allowEarly() { early = true; }
    public boolean early() { return early; }
    public void segment() { segments.incrementAndGet(); }

    public void latest(String name) {
        fields.put(name + "Us", (System.nanoTime() - origin) / 1000);
    }

    public void segmentSent(int seq, long bytes, int rate) {
        fields.put("lastSeq", seq);
        fields.merge("wsAudioBytes", bytes, (a, b) -> (long) a + (long) b);
        fields.put("sampleRate", rate);
        latest("wsAudioSent");
    }

    public void at(String name, long nanos) {
        fields.putIfAbsent(name + "Us", (nanos - origin) / 1000);
    }

    public void mark(String name) { at(name, System.nanoTime()); }
    public static void point(String name) {
        var trace = current();
        if (trace != null) trace.mark(name);
    }

    public static void guidedAction(org.dromara.ai.service.model.GuidedTurnDecision.Action action, boolean direct) {
        var trace = current();
        if (trace == null) return;
        trace.fields.put("decisionAction", action.name());
        trace.fields.put("deterministic", direct);
    }

    public static void count(String name, int value) {
        var trace = current();
        if (trace != null) trace.fields.put(name, value);
    }

    public static void retrieval(String source, String reason, int hits, Double faqScore, Double faqThreshold,
                                 Double documentScore, Double documentThreshold) {
        var trace = current();
        if (trace == null) return;
        trace.fields.put("knowledgeSource", source);
        trace.fields.put("knowledgeReason", reason);
        trace.fields.put("knowledgeHits", hits);
        if (faqScore != null) trace.fields.put("faqBest", faqScore);
        if (faqThreshold != null) trace.fields.put("faqThreshold", faqThreshold);
        if (documentScore != null) trace.fields.put("documentBest", documentScore);
        if (documentThreshold != null) trace.fields.put("documentThreshold", documentThreshold);
    }

    public static void retry() {
        var trace = current();
        if (trace != null) trace.retries.incrementAndGet();
    }

    public void finish(String outcome) {
        if (!ended.compareAndSet(false, true)) return;
        ACTIVE.remove(key, this);
        discardSpeechPreview();
        var pending = inFlight.getAndSet(null);
        if (pending != null) pending.cancel(true);
        var body = lines.getAndSet(null);
        if (body != null) body.close();
        mark("end");
        log.info("AI_TURN_PERF callId={} leg={} tenant={} sessionId={} turnId={} generation={} requestId={} outcome={} "
            + "origin=javaTurnInput modelPosts={} retries={} httpTtsParts={} lastVoiceFrame=NA vadEnd=NA "
            + "asrFirstText=NA asrProviderFinal=NA pluginBufferClock=NA fsPlaybackStart=NA firstRtp=NA metrics={}",
            call, key.leg, key.tenant, session, key.turn, generation, requestId, outcome, requests.get(), retries.get(), segments.get(), snapshot());
    }

    public static Attempt attempt(Map<String, Object> body) {
        var trace = current();
        if (trace == null) return null;
        Object options = body.get("chat_template_kwargs");
        Object thinking = options instanceof Map<?, ?> map ? map.get("enable_thinking") : null;
        return trace.new Attempt(Boolean.TRUE.equals(body.get("stream")), thinking instanceof Boolean b ? b : "NA");
    }

    public final class Attempt {
        private final String prefix = "model" + requests.incrementAndGet() + ".";
        private final long start = System.nanoTime();

        private Attempt(boolean stream, Object thinking) {
            at(prefix + "requestReady", start);
            fields.put(prefix + "stream", stream);
            fields.put(prefix + "thinkingRequested", thinking);
            fields.put(prefix + "thinkingEffective", "NA");
            for (String name : List.of("firstContentUs", "firstBodyByteUs", "bodyDoneUs", "firstSseUs", "inputTokens", "outputTokens", "cachedTokens")) {
                fields.put(prefix + name, "NA");
            }
        }

        public void first(String name) {
            fields.replace(prefix + name + "Us", "NA", (System.nanoTime() - origin) / 1000);
        }

        public void complete() { first("bodyDone"); }

        public void parsed() { mark(prefix + "envelopeParsed"); }

        public void track(java.util.stream.Stream<String> stream) {
            lines.set(stream);
            if (!active()) stream.close();
        }

        // Only the HTTP exchange is cancellable. Never interrupt a thread doing business writes.
        public <T> HttpResponse<T> send(HttpClient client, HttpRequest request, HttpResponse.BodyHandler<T> handler)
            throws java.io.IOException, InterruptedException {
            if (!active()) throw new java.util.concurrent.CancellationException();
            mark(prefix + "httpStart");
            var pending = client.sendAsync(request, observe(handler));
            inFlight.set(pending);
            if (!active()) pending.cancel(true);
            try {
                return pending.get();
            } catch (java.util.concurrent.ExecutionException ex) {
                throw new java.io.IOException("Model HTTP exchange failed", ex.getCause());
            } catch (InterruptedException ex) {
                pending.cancel(true);
                throw ex;
            } finally {
                inFlight.compareAndSet(pending, null);
            }
        }

        public void usage(JsonNode response) {
            JsonNode usage = response.path("usage");
            tokens("inputTokens", usage.path("prompt_tokens"));
            tokens("outputTokens", usage.path("completion_tokens"));
            tokens("cachedTokens", usage.path("prompt_tokens_details").path("cached_tokens"));
        }

        private void tokens(String name, JsonNode value) {
            if (value.isIntegralNumber()) fields.put(prefix + name, value.asLong());
        }

        // Mark the first non-empty body buffer, not the receipt of HTTP headers.
        public <T> HttpResponse.BodyHandler<T> observe(HttpResponse.BodyHandler<T> handler) {
            return info -> {
                mark(prefix + "headers");
                fields.put(prefix + "status", info.statusCode());
                var downstream = handler.apply(info);
                return new HttpResponse.BodySubscriber<T>() {
                    private boolean seen;
                    public CompletionStage<T> getBody() { return downstream.getBody(); }
                    public void onSubscribe(Flow.Subscription sub) { downstream.onSubscribe(sub); }
                    public void onNext(List<ByteBuffer> chunks) {
                        if (!seen && chunks.stream().anyMatch(ByteBuffer::hasRemaining)) {
                            seen = true;
                            first("firstBodyByte");
                        }
                        downstream.onNext(chunks);
                    }
                    public void onError(Throwable error) { downstream.onError(error); }
                    public void onComplete() { complete(); downstream.onComplete(); }
                };
            };
        }
    }
}
