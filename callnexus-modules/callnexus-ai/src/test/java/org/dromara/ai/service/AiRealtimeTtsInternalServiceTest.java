package org.dromara.ai.service;

import org.dromara.ai.domain.AiSpeechProvider;
import org.dromara.ai.domain.request.AiRealtimeTtsRequest;
import org.dromara.ai.mapper.AiSpeechProviderMapper;
import org.dromara.ai.provider.StreamingTtsListener;
import org.dromara.ai.provider.StreamingTtsProvider;
import org.dromara.ai.provider.StreamingTtsProviderRegistry;
import org.dromara.ai.provider.StreamingTtsSession;
import org.dromara.ai.provider.TtsProviderRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@org.junit.jupiter.api.Tag("dev")
class AiRealtimeTtsInternalServiceTest {
    @Test
    void cachesOnlyCompleteOpeningPcmForTheSameTenantAndText() {
        var mapper = mock(AiSpeechProviderMapper.class);
        var provider = new AiSpeechProvider();
        provider.setId(1L);
        provider.setProviderType("TEST");
        provider.setDefaultVoice("voice");
        provider.setTtsEnabled(true);
        when(mapper.selectOne(any())).thenReturn(provider);
        var registry = mock(StreamingTtsProviderRegistry.class);
        var streaming = mock(StreamingTtsProvider.class);
        when(registry.get("TEST")).thenReturn(streaming);
        var callback = new AtomicReference<StreamingTtsListener>();
        when(streaming.open(any(), any(), any())).thenAnswer(invocation -> {
            callback.set(invocation.getArgument(2));
            return mock(StreamingTtsSession.class);
        });
        var service = new AiRealtimeTtsInternalService(null, mapper, mock(TtsProviderRegistry.class),
            registry, null, mock(ThreadPoolTaskScheduler.class));
        var request = new AiRealtimeTtsRequest();
        request.setTenantId("tenant-a");
        request.setText("Hello");
        request.setVoice("voice");
        request.setSampleRate(8000);
        request.setFormat("pcm");
        var cancelled = service.generateStream(request, mock(StreamingTtsListener.class), true);
        callback.get().onAudio(new byte[]{3, 4});
        cancelled.cancel();
        callback.get().onCompleted();
        assertNull(service.findCachedForStream(request));

        service.generateStream(request, mock(StreamingTtsListener.class), true);
        callback.get().onAudio(new byte[]{1, 2});
        callback.get().onAudio(new byte[]{3, 4});
        assertNull(service.findCachedForStream(request));
        callback.get().onCompleted();
        assertArrayEquals(new byte[]{1, 2, 3, 4}, service.findCachedForStream(request).bytes());
        request.setTenantId("tenant-b");
        assertNull(service.findCachedForStream(request));
    }

    @Test
    void shouldReleaseProviderSessionAndTimerWhenCancelled() {
        StreamingTtsSession session = mock(StreamingTtsSession.class);
        ScheduledFuture<?> timer = mock(ScheduledFuture.class);
        AiRealtimeTtsInternalService.StreamingExecution execution =
            new AiRealtimeTtsInternalService.StreamingExecution();
        execution.attachSession(session);
        execution.attachTimer(timer);

        execution.cancel();

        assertTrue(execution.isFinished());
        verify(timer).cancel(false);
        verify(session).close();
    }

    @Test
    void shouldImmediatelyReleaseResourcesAttachedAfterCancellation() {
        StreamingTtsSession session = mock(StreamingTtsSession.class);
        ScheduledFuture<?> timer = mock(ScheduledFuture.class);
        AiRealtimeTtsInternalService.StreamingExecution execution =
            new AiRealtimeTtsInternalService.StreamingExecution();

        execution.cancel();
        execution.attachSession(session);
        execution.attachTimer(timer);

        verify(timer).cancel(false);
        verify(session).close();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void timeoutStopsSessionAndIgnoresLateAudio(boolean received) {
        var mapper = mock(AiSpeechProviderMapper.class);
        var provider = new AiSpeechProvider();
        provider.setProviderType("TEST");
        when(mapper.selectOne(any())).thenReturn(provider);
        var registry = mock(StreamingTtsProviderRegistry.class);
        var streaming = mock(StreamingTtsProvider.class);
        when(registry.get("TEST")).thenReturn(streaming);
        var callback = org.mockito.ArgumentCaptor.forClass(StreamingTtsListener.class);
        var session = mock(StreamingTtsSession.class);
        when(streaming.open(any(), any(), callback.capture())).thenReturn(session);
        var scheduler = mock(ThreadPoolTaskScheduler.class);
        var tick = org.mockito.ArgumentCaptor.forClass(Runnable.class);
        var timer = mock(ScheduledFuture.class);
        when(scheduler.scheduleWithFixedDelay(tick.capture(), any(java.time.Duration.class))).thenReturn(timer);
        var clock = new java.util.concurrent.atomic.AtomicLong();
        var service = new AiRealtimeTtsInternalService(null, mapper, mock(TtsProviderRegistry.class), registry, null, scheduler) {
            @Override long nowNanos() { return clock.get(); }
        };
        var request = new AiRealtimeTtsRequest();
        request.setTenantId("tenant-a");
        request.setText("Test");
        request.setSampleRate(8000);
        var listener = mock(StreamingTtsListener.class);
        var execution = service.generateStream(request, listener);
        if (received) callback.getValue().onAudio(new byte[]{1, 2});
        clock.set(java.time.Duration.ofSeconds(received ? 10 : 15).toNanos());
        tick.getValue().run();
        tick.getValue().run();
        callback.getValue().onAudio(new byte[]{3, 4});
        callback.getValue().onCompleted();
        assertTrue(execution.isFinished());
        verify(timer).cancel(false);
        verify(session).close();
        verify(listener).onError(any());
        verify(listener, org.mockito.Mockito.times(received ? 1 : 0)).onAudio(any());
        verify(listener, org.mockito.Mockito.never()).onCompleted();
    }
}
