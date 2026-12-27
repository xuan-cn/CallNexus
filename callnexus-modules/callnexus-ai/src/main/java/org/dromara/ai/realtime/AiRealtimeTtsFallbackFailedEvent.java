package org.dromara.ai.realtime;

public record AiRealtimeTtsFallbackFailedEvent(String tenantId, String callId, String turnId, Integer sequence) {}
