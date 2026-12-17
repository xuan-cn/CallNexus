package org.dromara.ai.service;

import org.dromara.ai.domain.AiSpeechProvider;
import org.dromara.ai.provider.*;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class FunAsrMrcpTest {
    @Test void httpBridgeUsesSelectedRealtimeEndpointWithoutChangingRecordingConfig() {
        var selector = mock(AiSpeechProviderSelector.class);
        var provider = new AiSpeechProvider();
        provider.setProviderType("FUNASR");
        provider.setRecordingAsrEndpointUrl("http://recording/");
        provider.setStreamingAsrEndpointUrl("http://realtime/");
        provider.setStreamingAsrModel("sensevoice");
        when(selector.requireDefaultStreamingAsr()).thenReturn(provider);
        var http = mock(AsrProvider.class);
        when(http.providerType()).thenReturn("FUNASR");
        when(http.transcribe(any(), any())).thenReturn(new AsrTranscribeResult(" 对 ", List.of()));
        var service = new AiRealtimeAsrInternalService(null, new AsrProviderRegistry(List.of(http)), selector, null);
        assertEquals("对", service.streamInTenant(1L, 8000, new ByteArrayInputStream(new byte[640])).text());
        verify(http).transcribe(argThat(p -> "http://realtime/".equals(p.getRecordingAsrEndpointUrl())),
            argThat(r -> r.sampleRate() == 8000 && r.audioBytes().length == 640));
        verify(selector, never()).requireDefaultRecordingAsr();
        assertEquals("http://recording/", provider.getRecordingAsrEndpointUrl());
        assertThrows(ServiceException.class, () -> service.streamInTenant(1L, 8000, new ByteArrayInputStream(new byte[1])));
    }
}
