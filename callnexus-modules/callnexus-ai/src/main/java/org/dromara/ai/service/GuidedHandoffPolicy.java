package org.dromara.ai.service;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

public record GuidedHandoffPolicy(String queueCode, String extraPhrases, Integer faultHandoffTimeoutSeconds) {
    public static final int DEFAULT_FAULT_TIMEOUT_SECONDS = 5;

    public static int resolveFaultTimeoutSeconds(Integer configured) {
        return configured == null || configured < 1 || configured > 60 ? DEFAULT_FAULT_TIMEOUT_SECONDS : configured;
    }

    public long faultTimeoutMillis() {
        return resolveFaultTimeoutSeconds(faultHandoffTimeoutSeconds) * 1000L;
    }

    private static final Pattern SEPARATORS = Pattern.compile("[\\p{P}\\s\\p{Zs}]+");
    private static final List<String> DIRECT = List.of(
        "人工", "转人工", "请转人工", "帮我转人工", "我要转人工", "我要人工", "我要找人工",
        "我要找人工投诉", "我要找人工客服", "请帮我转人工", "转接人工", "请转接人工", "接人工客服");

    public boolean matches(String text) {
        String normalized = normalize(text);
        if (normalized.isEmpty()) return false;
        if (DIRECT.contains(normalized)) return true;
        return extraPhrases != null && Arrays.stream(extraPhrases.split("\\R"))
            .map(GuidedHandoffPolicy::normalize).anyMatch(normalized::equals);
    }

    private static String normalize(String text) {
        return text == null ? "" : SEPARATORS.matcher(text).replaceAll("");
    }
}
