package org.dromara.ai.service.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Keep the live phone decision prompt on the current step.
 * Section choice follows the operator prompt text, not a business word list.
 * Unknown layouts fall back to the full operator prompt.
 */
public final class GuidedBusinessPromptSlice {
    private static final Set<String> STOP = Set.of(
        "请问", "您好", "你好", "一下", "我家", "帮我", "什么", "怎么", "如何", "这个", "那个", "我们", "你们");

    private GuidedBusinessPromptSlice() {}

    public static String forTurn(String prompt, String speech, String previousReply, boolean collecting) {
        return forTurn(prompt, speech, previousReply, collecting, List.of());
    }

    public static String forTurn(String prompt, String speech, String previousReply, boolean collecting, List<String> fieldNames) {
        if (prompt == null || prompt.isBlank()) return prompt == null ? "" : prompt;
        String[] parts = prompt.split("(?=【)");
        if (parts.length < 4) return prompt;
        String haystack = (speech == null ? "" : speech) + " " + (previousReply == null ? "" : previousReply);
        List<String> tokens = tokens(haystack);
        StringBuilder selected = new StringBuilder();
        boolean topical = false;
        for (String part : parts) {
            String title = sectionTitle(part);
            boolean keep = title.isEmpty()
                || title.contains("优先")
                || title.contains("结束")
                || overlaps(part, tokens)
                || collecting && mentionsField(part, fieldNames);
            if (!keep) continue;
            selected.append(part);
            if (!title.isEmpty() && !title.contains("优先") && !title.contains("结束")) topical = true;
        }
        if (!topical) return prompt;
        String sliced = selected.toString().strip();
        return sliced.isEmpty() ? prompt : sliced;
    }

    private static String sectionTitle(String part) {
        if (part == null || !part.startsWith("【")) return "";
        int end = part.indexOf('】');
        return end < 0 ? "" : part.substring(0, end + 1);
    }

    private static boolean mentionsField(String part, List<String> fieldNames) {
        if (fieldNames == null) return false;
        for (String name : fieldNames) {
            if (name != null && name.strip().length() >= 2 && part.contains(name.strip())) return true;
        }
        return false;
    }

    private static boolean overlaps(String part, List<String> tokens) {
        for (String token : tokens) if (part.contains(token)) return true;
        return false;
    }

    private static List<String> tokens(String text) {
        var tokens = new ArrayList<String>();
        if (text == null) return tokens;
        for (String piece : text.split("[^\\p{IsHan}A-Za-z0-9]+")) {
            if (piece.length() < 2 || STOP.contains(piece)) continue;
            tokens.add(piece);
            if (piece.length() >= 4) {
                tokens.add(piece.substring(0, 2));
                tokens.add(piece.substring(piece.length() - 2));
            }
            for (int i = 0; i + 1 < piece.length(); i++) {
                String gram = piece.substring(i, i + 2);
                if (!STOP.contains(gram)) tokens.add(gram);
            }
        }
        return tokens;
    }
}
