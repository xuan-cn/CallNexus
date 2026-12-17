package org.dromara.ai.service;

import org.dromara.ai.domain.AiSpeechProvider;
import org.dromara.ai.provider.AsrSegment;
import org.dromara.ai.provider.AsrTranscribeResult;
import org.dromara.ai.provider.StreamingAsrListener;
import org.dromara.ai.provider.StreamingAsrProvider;
import org.dromara.ai.provider.StreamingAsrProviderRegistry;
import org.dromara.ai.provider.StreamingAsrRequest;
import org.dromara.ai.provider.StreamingAsrSession;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.resource.node.service.FreeSwitchNodeQueryService;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@org.junit.jupiter.api.Tag("dev")
class AiRealtimeAsrInternalServiceTest {
    @Test
    void sendsAudioBeforeEofAndOnlyReturnsFinalText() {
        var selector = mock(AiSpeechProviderSelector.class);
        var provider = new AiSpeechProvider();
        provider.setProviderType("STREAM_TEST");
        when(selector.requireDefaultStreamingAsr()).thenReturn(provider);
        var adapter = mock(StreamingAsrProvider.class);
        when(adapter.providerType()).thenReturn("STREAM_TEST");
        var chunks = new ArrayList<byte[]>();
        boolean[] closed = {false};
        when(adapter.open(eq(provider), any(), any())).thenAnswer(invocation -> {
            StreamingAsrRequest request = invocation.getArgument(1);
            assertEquals(16000, request.sampleRate());
            assertEquals(true, request.metadata().get("mrcpStreamingTurn"));
            StreamingAsrListener listener = invocation.getArgument(2);
            return new StreamingAsrSession() {
                @Override
                public void send(byte[] audioBytes) {
                    chunks.add(audioBytes);
                    listener.onResult(new AsrSegment(1, null, null, "partial", null, false));
                }

                @Override
                public void finish() {
                    assertEquals(2, chunks.size());
                    listener.onCompleted(new AsrTranscribeResult("final", List.of()));
                }

                @Override
                public void close() {
                    closed[0] = true;
                }
            };
        });
        var service = new AiRealtimeAsrInternalService(null, null, selector,
            new StreamingAsrProviderRegistry(List.of(adapter)));
        byte[] pcm = new byte[642];
        pcm[0] = 0x12;
        pcm[1] = 0x34;
        var audio = new ByteArrayInputStream(pcm) {
            @Override
            public byte[] readNBytes(int length) {
                if (pos == 640) {
                    assertEquals(1, chunks.size());
                }
                try {
                    return super.readNBytes(length);
                } catch (java.io.IOException exception) {
                    throw new AssertionError(exception);
                }
            }
        };

        assertEquals("final", service.streamInTenant(1L, 8000, audio).text());
        assertTrue(closed[0]);
        assertEquals(1280, chunks.get(0).length);
        assertArrayEquals(new byte[]{0x12, 0x34, 0x12, 0x34},
            java.util.Arrays.copyOf(chunks.get(0), 4));
    }

    @Test
    void doesNotReadAudioOrOpenProviderWhenNodeAuthenticationFails() {
        var nodes = mock(FreeSwitchNodeQueryService.class);
        when(nodes.resolveEnabledNodeIdByAgentToken("000000", "node", "invalid")).thenReturn(null);
        var selector = mock(AiSpeechProviderSelector.class);
        var service = new AiRealtimeAsrInternalService(nodes, null, selector, null);
        var audio = mock(java.io.InputStream.class);

        assertThrows(ServiceException.class,
            () -> service.transcribeStream("node", "invalid", "000000", "audio/L16;rate=8000", audio));
        verifyNoInteractions(selector, audio);
    }
}
