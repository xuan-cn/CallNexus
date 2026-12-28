package org.dromara.ai.service;

import org.dromara.ai.domain.request.AiRealtimeTtsRequest;
import org.dromara.ai.provider.StreamingTtsListener;
import org.dromara.common.tenant.helper.TenantHelper;

import java.io.ByteArrayOutputStream;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicReference;

/** Single-use, turn-local PCM. No audio can leave this buffer until the WS consumer claims it. */
final class GuidedSpeechPreview implements StreamingTtsListener {
    private final PhoneTurnMetrics timing;
    private final AiRealtimeTtsInternalService tts;
    private final Executor executor;
    private final AiRealtimeTtsRequest request = new AiRealtimeTtsRequest();
    private final AtomicReference<AiRealtimeTtsInternalService.StreamingExecution> execution = new AtomicReference<>();
    private final ByteArrayOutputStream pcm = new ByteArrayOutputStream();
    private volatile FutureTask<Void> task;
    private volatile boolean discarded;
    private boolean completed;
    private boolean receivedAudio;
    private volatile boolean approved;
    private StreamingTtsListener target;

    GuidedSpeechPreview(PhoneTurnMetrics timing, AiRealtimeTtsInternalService tts, Executor executor,
                        String tenantId, String voice) {
        this.timing = timing;
        this.tts = tts;
        this.executor = executor;
        request.setTenantId(tenantId);
        request.setVoice(voice == null || voice.isBlank() || "default".equalsIgnoreCase(voice.trim()) ? null : voice.trim());
        request.setSampleRate(8000);
        request.setFormat("pcm");
    }

    void start(String reply) {
        if (discarded || !timing.active()) return;
        request.setText(reply);
        timing.mark("guidedReplyReady");
        task = new FutureTask<>(() -> {
            try {
                TenantHelper.dynamic(request.getTenantId(), () -> {
                    if (discarded || !timing.active()) return;
                    if (tts.findCachedForStream(request) != null) {
                        timing.mark("guidedPreviewCacheHit");
                        return;
                    }
                    // Some providers deliver PCM before finish() returns. Publish the cancellable
                    // handle first so WS can drain and subscribe without issuing a second synthesis.
                    var active = new AiRealtimeTtsInternalService.StreamingExecution();
                    execution.set(active);
                    if (discarded || !timing.active()) {
                        active.cancel();
                        return;
                    }
                    timing.mark("guidedPreviewStart");
                    tts.generatePreview(request, this, active);
                });
            } catch (RuntimeException unavailable) {
                onError("unavailable");
                var active = execution.get();
                if (active != null) active.cancel();
            }
        }, null);
        try {
            executor.execute(task);
        } catch (RuntimeException busy) {
            timing.mark("guidedPreviewRejected");
            discard();
        }
    }

    @Override public void onStarted() { }

    @Override
    public synchronized void onAudio(byte[] chunk) {
        if (discarded || completed || !timing.active() || chunk == null || chunk.length == 0) return;
        timing.mark("guidedPreviewPcm");
        receivedAudio = true;
        if (target != null) target.onAudio(chunk);
        else if (chunk.length <= 256 * 1024 - pcm.size()) pcm.writeBytes(chunk);
        else {
            timing.mark("guidedPreviewOverflow");
            discarded = true;
        }
    }

    @Override
    public synchronized void onCompleted() {
        if (discarded || completed) return;
        if (!receivedAudio) {
            timing.mark("guidedPreviewEmpty");
            onError("empty preview");
            return;
        }
        completed = true;
        if (!discarded && target != null && timing.active()) target.onCompleted();
    }

    @Override
    public synchronized void onError(String message) {
        if (discarded || completed) return;
        discarded = true;
        timing.mark("guidedPreviewFailed");
        if (target != null && timing.active()) target.onError(message);
    }

    boolean approve(String reply) {
        approved = !discarded && reply != null && reply.equals(request.getText());
        if (!approved && task != null) timing.mark("guidedPreviewDiscarded");
        return approved;
    }

    // Serialize the initial drain with subsequent provider callbacks. Never wait for startup.
    synchronized AiRealtimeTtsInternalService.StreamingExecution claim(AiRealtimeTtsRequest actual, StreamingTtsListener listener) {
        var active = execution.get();
        if (!approved || discarded || !timing.active() || target != null) return null;
        if (active == null) {
            timing.mark("guidedPreviewNotStarted");
            return null;
        }
        if (!Objects.equals(request.getTenantId(), actual.getTenantId())
            || !Objects.equals(request.getVoice(), actual.getVoice())
            || !Objects.equals(request.getSampleRate(), actual.getSampleRate())
            || !Objects.equals(request.getText(), actual.getText())) {
            timing.mark("guidedPreviewMismatch");
            return null;
        }
        if (!completed) timing.mark("guidedPreviewJoined");
        target = listener;
        timing.mark("guidedPreviewUsed");
        listener.onStarted();
        byte[] bytes = pcm.toByteArray();
        pcm.reset();
        for (int i = 0; i < bytes.length && timing.active(); i += 8192) {
            listener.onAudio(java.util.Arrays.copyOfRange(bytes, i, Math.min(bytes.length, i + 8192)));
        }
        if (completed) listener.onCompleted();
        return active;
    }

    void discard() {
        discarded = true;
        var pending = task;
        if (pending != null) pending.cancel(true);
        var active = execution.get();
        if (active != null) active.cancel();
    }
}
