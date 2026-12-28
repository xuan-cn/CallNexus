package org.dromara.ai.service;

import org.dromara.ai.domain.request.AiRealtimeTtsRequest;
import org.dromara.ai.provider.StreamingTtsListener;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@Tag("dev")
class GuidedSpeechPreviewTest {
    private final PhoneTurnMetrics timing = new PhoneTurnMetrics("tenant", "leg", "call", 1L, "turn", 1, 0, 0);
    private final AiRealtimeTtsInternalService service = mock(AiRealtimeTtsInternalService.class);
    private final StreamingTtsListener listener = mock(StreamingTtsListener.class);
    private final GuidedSpeechPreview preview = new GuidedSpeechPreview(timing, service, Runnable::run, "tenant", "default");
    private AiRealtimeTtsInternalService.StreamingExecution execution;

    private AiRealtimeTtsRequest start() {
        doAnswer(call -> {
            execution = call.getArgument(2);
            return null;
        }).when(service).generatePreview(any(), same(preview), any());
        timing.prepareSpeechPreview(preview);
        timing.previewSpeech("请问具体情况？");
        preview.onAudio(new byte[]{1, 2});
        verifyNoInteractions(listener);
        var request = new AiRealtimeTtsRequest();
        request.setTenantId("tenant");
        request.setText("请问具体情况？");
        request.setFormat("pcm");
        request.setSampleRate(8000);
        return request;
    }

    @Test
    void sendsBufferedThenLiveAudioExactlyOnce() {
        var request = start();
        timing.approveSpeechPreview(request.getText());
        assertThat(timing.claimSpeechPreview(request, listener)).isSameAs(execution);
        assertThat(timing.claimSpeechPreview(request, listener)).isNull();
        preview.onAudio(new byte[]{3, 4});
        preview.onCompleted();
        var order = inOrder(listener);
        order.verify(listener).onStarted();
        order.verify(listener).onAudio(new byte[]{1, 2});
        order.verify(listener).onAudio(new byte[]{3, 4});
        order.verify(listener).onCompleted();
        verifyNoMoreInteractions(listener);
    }

    @Test
    void consumerCanAttachBeforeProviderStartupReturns() {
        var request = new AiRealtimeTtsRequest();
        request.setTenantId("tenant");
        request.setText("请问具体情况？");
        request.setSampleRate(8000);
        request.setFormat("pcm");
        var claimed = new java.util.concurrent.atomic.AtomicReference<AiRealtimeTtsInternalService.StreamingExecution>();
        doAnswer(call -> {
            execution = call.getArgument(2);
            preview.onAudio(new byte[]{1, 2});
            timing.approveSpeechPreview(request.getText());
            claimed.set(timing.claimSpeechPreview(request, listener));
            preview.onAudio(new byte[]{3, 4});
            preview.onCompleted();
            return null;
        }).when(service).generatePreview(any(), same(preview), any());
        timing.prepareSpeechPreview(preview);
        timing.previewSpeech(request.getText());
        assertThat(claimed.get()).isNotNull().isSameAs(execution);
        var order = inOrder(listener);
        order.verify(listener).onStarted();
        order.verify(listener).onAudio(new byte[]{1, 2});
        order.verify(listener).onAudio(new byte[]{3, 4});
        order.verify(listener).onCompleted();
        verifyNoMoreInteractions(listener);
    }

    @Test
    void rewrittenReplyDiscardsAudio() {
        var request = start();
        timing.approveSpeechPreview("请问您所在的小区？");
        assertThat(timing.claimSpeechPreview(request, listener)).isNull();
        verifyNoInteractions(listener);
        assertThat(execution.isFinished()).isTrue();
    }

    @Test
    void interruptDiscardsEvenApprovedAudio() {
        var request = start();
        timing.approveSpeechPreview(request.getText());
        timing.finish("INVALIDATED");
        preview.onCompleted();
        assertThat(timing.claimSpeechPreview(request, listener)).isNull();
        verifyNoInteractions(listener);
    }
}
