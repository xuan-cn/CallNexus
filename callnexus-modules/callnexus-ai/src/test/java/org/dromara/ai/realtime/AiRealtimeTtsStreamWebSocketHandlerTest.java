package org.dromara.ai.realtime;

import org.dromara.ai.provider.StreamingTtsListener;
import org.dromara.ai.service.AiRealtimeTtsInternalService;
import org.dromara.ai.service.PhoneTurnMetrics;
import org.dromara.common.core.utils.SpringUtils;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.concurrent.atomic.AtomicReference;

import static org.mockito.Mockito.*;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

@org.junit.jupiter.api.Tag("dev")
class AiRealtimeTtsStreamWebSocketHandlerTest {

    @Test
    void shouldSplitHttpFallbackAtNaturalSentenceBoundaries() {
        String text = "那等您办理了入院手续再来电申请。感谢您的接听，祝您早日康复。请您先挂机，再见！";

        assertEquals(List.of(
            "那等您办理了入院手续再来电申请。",
            "感谢您的接听，祝您早日康复。",
            "请您先挂机，再见！"
        ), AiRealtimeTtsStreamWebSocketHandler.splitHttpFallbackText(text));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void noReplayOrLateAudioAfterFirstChunk(boolean interrupt) throws Exception {
        var tts = mock(AiRealtimeTtsInternalService.class);
        var registry = new AiRealtimeTtsConnectionRegistry();
        var consumer = new AtomicReference<Runnable>();
        var handler = new AiRealtimeTtsStreamWebSocketHandler(tts, consumer::set,
            task -> { throw new AssertionError("unexpected HTTP replay"); },
            mock(ThreadPoolTaskScheduler.class), registry, event -> {});
        var session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn("ws");
        when(session.isOpen()).thenReturn(true);
        long start = System.nanoTime();
        var trace = new PhoneTurnMetrics("tenant", "leg", "call", 1L, "turn-1", 3, start, start);
        trace.register();
        try (var ignored = mockStatic(SpringUtils.class)) {
            when(tts.generateStream(any(), any())).thenAnswer(invocation -> {
                org.junit.jupiter.api.Assertions.assertSame(trace, PhoneTurnMetrics.current());
                StreamingTtsListener listener = invocation.getArgument(1);
                listener.onAudio(new byte[]{1, 2});
                if (interrupt) {
                    trace.finish("BARGE_IN");
                    assertEquals(1, registry.cancelByCallIdAndTurnId("leg", "turn-1"));
                } else {
                    listener.onError("upstream unavailable");
                }
                listener.onAudio(new byte[]{3, 4});
                return new AiRealtimeTtsInternalService.StreamingExecution();
            });
            handler.afterConnectionEstablished(session);
            for (String message : List.of(
                """
                {"type":"start","tenantId":"tenant","callId":"leg","turnId":"turn-1","sampleRate":8000}
                """,
                """
                {"type":"text","seq":1,"text":"hello"}
                """,
                """
                {"type":"flush","lastSeq":1}
                """)) {
                handler.handleTextMessage(session, new TextMessage(message));
            }
            consumer.get().run();
            verify(session, times(1)).sendMessage(any(BinaryMessage.class));
            verify(tts, never()).generateForStream(any());
            assertEquals(0, registry.cancelByCallId("leg"));
        } finally {
            trace.finish("END");
        }
    }
}
