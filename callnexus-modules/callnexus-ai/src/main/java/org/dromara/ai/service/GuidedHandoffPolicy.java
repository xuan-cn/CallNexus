package org.dromara.ai.service;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

public record GuidedHandoffPolicy(String queueCode, String extraPhrases) {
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
