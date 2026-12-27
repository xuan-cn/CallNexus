package org.dromara.ai.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.ai.domain.AiSpeechProvider;
import org.dromara.ai.domain.response.AiRealtimeAsrResponse;
import org.dromara.ai.provider.AsrProviderRegistry;
import org.dromara.ai.provider.FunAsrStreamingProvider;
import org.dromara.ai.provider.AsrSegment;
import org.dromara.ai.provider.AsrTranscribeRequest;
import org.dromara.ai.provider.AsrTranscribeResult;
import org.dromara.ai.provider.StreamingAsrListener;
import org.dromara.ai.provider.StreamingAsrProviderRegistry;
import org.dromara.ai.provider.StreamingAsrRequest;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.resource.node.service.FreeSwitchNodeQueryService;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * AI 实时 ASR 桥接服务，与 {@link AiRealtimeTtsInternalService} 对称：
 * /tts 是“文本进、音频出”，/asr 是“音频进、文本出”。
 * 供 UniMRCP callnexusrecog 插件收齐一句语音后整段 POST 调用。
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AiRealtimeAsrInternalService {

    private static final int DEFAULT_SAMPLE_RATE = 8000;
    private static final int MAX_AUDIO_BYTES = 20 * 1024 * 1024;
    private static final String DEFAULT_LANGUAGE = "zh-CN";
    private static final String BUSINESS_TYPE = "AI_REALTIME_MRCP";

    private final FreeSwitchNodeQueryService nodeQueryService;
    private final AsrProviderRegistry asrProviderRegistry;
    private final AiSpeechProviderSelector speechProviderSelector;
    private final StreamingAsrProviderRegistry streamingAsrRegistry;

    public AiRealtimeAsrResponse transcribeStream(String nodeCode, String nodeToken, String tenantId,
                                                  String contentType, InputStream audio) {
        if (StringUtils.isBlank(tenantId) || StringUtils.isBlank(nodeCode) || StringUtils.isBlank(nodeToken)) {
            throw new ServiceException("AI 实时 ASR 节点鉴权失败");
        }
        Long nodeId = nodeQueryService.resolveEnabledNodeIdByAgentToken(tenantId, nodeCode, nodeToken);
        if (nodeId == null) {
            throw new ServiceException("AI 实时 ASR 节点鉴权失败");
        }
        AudioFormat format = parseContentType(contentType);
        int rate = format.sampleRate();
        if (!"pcm".equals(format.format()) || (rate != 8000 && rate != 16000)) {
            throw new ServiceException("流式 ASR 只接受 8kHz 或 16kHz 单声道 PCM");
        }
        return TenantHelper.dynamic(tenantId, () -> streamInTenant(nodeId, rate, audio));
    }

    AiRealtimeAsrResponse streamInTenant(Long nodeId, int rate, InputStream audio) {
        long started = System.nanoTime();
        String asrRequestId = java.util.UUID.randomUUID().toString();
        var provider = speechProviderSelector.requireDefaultStreamingAsr();
        boolean sentence = FunAsrStreamingProvider.sentenceMode(provider);
        log.info("AI MRCP ASR 路由，nodeId={}，providerId={}，providerCode={}，type={}，mode={}",
            nodeId, provider.getId(), provider.getProviderCode(), provider.getProviderType(),
            sentence ? "HTTP_SENTENCE" : "STREAMING");
        if (sentence) {
            byte[] pcm;
            try {
                pcm = audio.readNBytes(MAX_AUDIO_BYTES + 1);
                // EOF is not the last voiced sample.
            } catch (IOException e) {
                throw new ServiceException("FunASR 音频连接已断开");
            }
            if (pcm.length == 0 || pcm.length > MAX_AUDIO_BYTES || (pcm.length & 1) != 0) {
                throw new ServiceException("FunASR PCM 长度无效");
            }
            long eof = System.nanoTime();
            // The recording default may be a different provider. Keep this turn on the selected realtime endpoint.
            var target = new AiSpeechProvider();
            org.springframework.beans.BeanUtils.copyProperties(provider, target);
            target.setRecordingAsrEndpointUrl(FunAsrStreamingProvider.endpoint(provider));
            target.setRecordingAsrModel(StringUtils.blankToDefault(provider.getStreamingAsrModel(), provider.getRecordingAsrModel()));
            long dispatch = System.nanoTime();
            var recognized = asrProviderRegistry.get(target.getProviderType()).transcribe(target,
                new AsrTranscribeRequest(pcm, "pcm", rate, BUSINESS_TYPE, Map.of("nodeId", nodeId)));
            long finished = System.nanoTime();
            log.info("AI_ASR_PERF asrRequestId={} nodeId={} mode=HTTP_SENTENCE requestToEofUs={} "
                + "providerUs={} requestToFinalUs={} firstPartial=NA lastVoiceFrame=NA vadEnd=NA",
                asrRequestId, nodeId, (eof - started) / 1000, (finished - dispatch) / 1000, (finished - started) / 1000);
            return new AiRealtimeAsrResponse(StringUtils.trimToEmpty(recognized.fullText()), confidenceOf(recognized), DEFAULT_LANGUAGE);
        }
        var result = new CompletableFuture<AsrTranscribeResult>();
        var firstText = new AtomicBoolean();
        var listener = new StreamingAsrListener() {
            @Override
            public void onResult(AsrSegment segment) {
                if (StringUtils.isNotBlank(segment.text()) && firstText.compareAndSet(false, true)) {
                    log.info("AI MRCP 流式 ASR 首字，asrRequestId={}，nodeId={}，final={}，requestToFirstTextMs={}",
                        asrRequestId, nodeId, segment.finalResult(), (System.nanoTime() - started) / 1_000_000L);
                }
            }

            @Override
            public void onCompleted(AsrTranscribeResult finalResult) {
                result.complete(finalResult);
            }

            @Override
            public void onError(String message) {
                result.completeExceptionally(new ServiceException(message));
            }
        };
        var request = new StreamingAsrRequest("pcm", 16000, DEFAULT_LANGUAGE,
            Map.of("nodeId", nodeId, "mrcpStreamingTurn", true));
        try (var session = streamingAsrRegistry.get(provider.getProviderType()).open(provider, request, listener)) {
            int total = 0;
            // Batch 40 ms; readNBytes also keeps PCM sample boundaries across transport chunks.
            for (byte[] pcm; (pcm = audio.readNBytes(rate * 2 * 40 / 1000)).length > 0; ) {
                total += pcm.length;
                if ((pcm.length & 1) != 0 || total > MAX_AUDIO_BYTES) {
                    throw new ServiceException("流式 ASR PCM 长度无效");
                }
                if (result.isDone()) {
                    throw new ServiceException("流式 ASR 在音频结束前关闭");
                }
                session.send(rate == 8000 ? upsamplePcm(pcm) : pcm);
            }
            if (total == 0) {
                throw new ServiceException("ASR 音频不能为空");
            }
            long finishedAudio = System.nanoTime();
            session.finish();
            AsrTranscribeResult recognized = result.get(5, TimeUnit.SECONDS);
            String transcript = recognized == null ? null : recognized.fullText();
            long finished = System.nanoTime();
            log.info("AI_ASR_PERF asrRequestId={} nodeId={} mode=STREAM sampleRate={} bytes={} requestToEofUs={} "
                + "audioEndToFinalUs={} requestToFinalUs={} lastVoiceFrame=NA vadEnd=NA",
                asrRequestId, nodeId, rate, total, (finishedAudio - started) / 1000,
                (finished - finishedAudio) / 1000, (finished - started) / 1000);
            return new AiRealtimeAsrResponse(StringUtils.blankToDefault(transcript, "").trim(),
                confidenceOf(recognized), DEFAULT_LANGUAGE);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ServiceException("流式 ASR 已中断");
        } catch (IOException exception) {
            throw new ServiceException("流式 ASR 音频连接已断开");
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException exception) {
            throw new ServiceException("流式 ASR 未取得最终结果");
        }
    }

    private static byte[] upsamplePcm(byte[] input) {
        byte[] output = new byte[input.length * 2];
        for (int i = 0; i < input.length; i += 2) {
            output[i * 2] = output[i * 2 + 2] = input[i];
            output[i * 2 + 1] = output[i * 2 + 3] = input[i + 1];
        }
        return output;
    }

    public AiRealtimeAsrResponse transcribe(String nodeCode, String nodeToken, String tenantId,
                                            String contentType, String language, String callUuid,
                                            Long agentId, Long flowId, byte[] audio) {
        validateRequest(nodeCode, nodeToken, tenantId, audio);
        long authStarted = System.nanoTime();
        Long nodeId = nodeQueryService.resolveEnabledNodeIdByAgentToken(tenantId, nodeCode, nodeToken);
        if (nodeId == null) {
            throw new ServiceException("AI 实时 ASR 节点鉴权失败");
        }
        log.info("AI ASR 节点校验耗时，nodeId={}，callUuid={}，authMs={}", nodeId, callUuid, (System.nanoTime() - authStarted) / 1_000_000L);
        return TenantHelper.dynamic(tenantId,
            () -> transcribeInTenant(nodeId, contentType, language, callUuid, agentId, flowId, audio));
    }

    private AiRealtimeAsrResponse transcribeInTenant(Long nodeId, String contentType, String language,
                                                     String callUuid, Long agentId, Long flowId, byte[] audio) {
        long localStarted = System.nanoTime();
        AiSpeechProvider provider = defaultRealtimeAsrProvider();
        AudioFormat audioFormat = parseContentType(contentType);
        String resolvedLanguage = StringUtils.isBlank(language) ? DEFAULT_LANGUAGE : language;

        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("nodeId", nodeId);
        metadata.put("language", resolvedLanguage);
        if (StringUtils.isNotBlank(callUuid)) {
            metadata.put("callUuid", callUuid);
        }
        if (agentId != null) {
            metadata.put("agentId", agentId);
        }
        if (flowId != null) {
            metadata.put("flowId", flowId);
        }

        long startNanos = System.nanoTime();
        log.info("AI ASR 调用前准备，nodeId={}，callUuid={}，providerCode={}，localPrepareMs={}，pcmDurationMs={}", nodeId, callUuid, provider.getProviderCode(),
            (startNanos - localStarted) / 1_000_000L, "pcm".equals(audioFormat.format()) ? audio.length * 1000L / (audioFormat.sampleRate() * 2L) : null);
        AsrTranscribeResult result;
        try {
            result = asrProviderRegistry.get(provider.getProviderType()).transcribe(provider,
                new AsrTranscribeRequest(audio, audioFormat.format(), audioFormat.sampleRate(), BUSINESS_TYPE, metadata));
        } catch (ServiceException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new ServiceException("AI 实时 ASR 调用失败：" + exception.getMessage());
        }
        long costMs = (System.nanoTime() - startNanos) / 1_000_000L;

        String text = result == null ? null : result.fullText();
        Double confidence = confidenceOf(result);
        log.info("AI 实时 ASR 识别完成，nodeId={}，providerCode={}，format={}，sampleRate={}，audioBytes={}，textLength={}，confidence={}，costMs={}",
            nodeId, provider.getProviderCode(), audioFormat.format(), audioFormat.sampleRate(), audio.length,
            StringUtils.isBlank(text) ? 0 : text.length(), confidence, costMs);
        return new AiRealtimeAsrResponse(StringUtils.isBlank(text) ? "" : text.trim(), confidence, resolvedLanguage);
    }

    private AiSpeechProvider defaultRealtimeAsrProvider() {
        // UniMRCP sends one completed utterance to this endpoint, so select the finite-audio ASR capability.
        return speechProviderSelector.requireDefaultRecordingAsr();
    }

    private void validateRequest(String nodeCode, String nodeToken, String tenantId, byte[] audio) {
        if (StringUtils.isBlank(nodeCode) || StringUtils.isBlank(nodeToken)) {
            throw new ServiceException("AI 实时 ASR 节点鉴权失败");
        }
        if (StringUtils.isBlank(tenantId)) {
            throw new ServiceException("租户ID不能为空");
        }
        if (audio == null || audio.length == 0) {
            throw new ServiceException("ASR 音频不能为空");
        }
        if (audio.length > MAX_AUDIO_BYTES) {
            throw new ServiceException("ASR 音频不能超过 20MB");
        }
    }

    private AudioFormat parseContentType(String contentType) {
        if (StringUtils.isBlank(contentType)) {
            return new AudioFormat("pcm", DEFAULT_SAMPLE_RATE);
        }
        String lower = contentType.toLowerCase(Locale.ROOT);
        int sampleRate = parseRate(lower);
        int resolvedSampleRate = sampleRate <= 0 ? DEFAULT_SAMPLE_RATE : sampleRate;
        if (lower.startsWith("audio/wav") || lower.startsWith("audio/x-wav") || lower.startsWith("audio/wave")) {
            return new AudioFormat("wav", resolvedSampleRate);
        }
        // audio/L16、audio/pcm、application/octet-stream 等均按裸 PCM 处理
        return new AudioFormat("pcm", resolvedSampleRate);
    }

    private int parseRate(String lowerContentType) {
        int idx = lowerContentType.indexOf("rate=");
        if (idx < 0) {
            return -1;
        }
        int start = idx + "rate=".length();
        StringBuilder digits = new StringBuilder();
        for (int i = start; i < lowerContentType.length(); i++) {
            char ch = lowerContentType.charAt(i);
            if (ch >= '0' && ch <= '9') {
                digits.append(ch);
            } else {
                break;
            }
        }
        if (digits.length() == 0) {
            return -1;
        }
        try {
            return Integer.parseInt(digits.toString());
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private Double confidenceOf(AsrTranscribeResult result) {
        if (result == null || result.segments() == null || result.segments().isEmpty()) {
            return null;
        }
        double max = 0;
        boolean found = false;
        for (AsrSegment segment : result.segments()) {
            if (segment.confidence() != null) {
                found = true;
                max = Math.max(max, segment.confidence().doubleValue());
            }
        }
        return found ? max : null;
    }

    private record AudioFormat(String format, int sampleRate) {
    }
}
