package org.dromara.ai.provider;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.dromara.ai.domain.AiSpeechProvider;
import org.dromara.ai.speech.definition.SpeechCapability;
import org.dromara.ai.speech.definition.SpeechProviderDefinitionRegistry;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.net.http.WebSocket;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class FunAsrStreamingProviderTest {
    @Test void registryAndModeSelection() {
        var registry = new StreamingAsrProviderRegistry(List.of(new FunAsrStreamingProvider(new ObjectMapper())));
        assertEquals("FUNASR", registry.get("FUNASR").providerType());
        assertTrue(new SpeechProviderDefinitionRegistry().get("FUNASR").capabilities().get(SpeechCapability.STREAMING_ASR).supported());
        var config = new AiSpeechProvider();
        config.setProviderType("FUNASR");
        config.setRecordingAsrEndpointUrl("http://local/recognize");
        assertTrue(FunAsrStreamingProvider.sentenceMode(config));
        config.setStreamingAsrEndpointUrl("ws://local:10095");
        assertFalse(FunAsrStreamingProvider.sentenceMode(config));
        assertThrows(ServiceException.class, () -> FunAsrStreamingProvider.validateAddress("ws://local", false));
        assertThrows(ServiceException.class, () -> FunAsrStreamingProvider.validateAddress("file:///bad", true));
    }

    @Test void onlyCorrectedTextIsReturnedAfterFinish() throws Exception {
        var listener = mock(StreamingAsrListener.class);
        var ws = mock(WebSocket.class);
        when(ws.sendText(anyString(), eq(true))).thenReturn(CompletableFuture.completedFuture(ws));
        var session = new FunAsrStreamingProvider.Session(new ObjectMapper(), listener, true);
        session.onOpen(ws);
        session.onText(ws, "{\"mode\":\"2pass-online\",", false);
        session.onText(ws, "\"text\":\"你\",\"is_final\":true}", true);
        session.accept("{\"mode\":\"2pass-offline\",\"text\":\"您好\",\"is_final\":true}");
        verify(listener, never()).onCompleted(any());
        session.finish();
        verify(ws).sendText("{\"is_speaking\":false}", true);
        session.accept("{\"mode\":\"2pass-offline\",\"text\":\"。\",\"is_final\":true}");
        verify(listener).onCompleted(argThat(result -> result.fullText().equals("您好。") && result.segments().size() == 2));
        session.close();
        verify(listener, never()).onError(any());
    }
}
