package org.dromara.ai.service;

import java.util.ArrayList;
import java.util.List;

/**
 * 流式文本分句器（线程不安全，每个会话请单独持有一个实例）。
 *
 * 分句策略：
 *  1) 缓冲区累积到达 MIN_LENGTH 前，不切分（避免过短片段）。
 *  2) 遇到句末标点（。！？；\n.!?;）立即切一句。
 *  3) 首段采用更短阈值，让电话用户尽快听到回复；后续段使用较长阈值保持自然度。
 *  4) 达到软阈值后优先在次级标点（，、,:：）切分，达到硬阈值后强制切分。
 */
public class SentenceSegmenter {

    private static final int MIN_LENGTH = 4;
    private static final int FIRST_SOFT_MAX = 8;
    private static final int FIRST_HARD_MAX = 16;
    private static final int FOLLOWUP_SOFT_MAX = 24;
    private static final int FOLLOWUP_HARD_MAX = 48;

    private static final String PRIMARY_STOPS = "。！？；\n.!?;";
    private static final String SECONDARY_STOPS = "，,:：";

    private final StringBuilder buffer = new StringBuilder();
    private boolean firstSegment = true;

    // Complete, approved replies: the terminal full stop must not hide an earlier pause.
    // Unlike incremental deltas, never hard-cut a phrase just to meet a length target.
    public static List<String> splitApprovedReply(String text) {
        if (text.length() < 20 || PROTECTED_TEXT.matcher(text).find()) return List.of(text);
        List<String> parts = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < text.length() - 6; i++) {
            int length = i + 1 - start;
            if (length < (parts.isEmpty() ? 10 : 16)) continue;
            if ("。；！？，,;".indexOf(text.charAt(i)) < 0) continue;
            if ("，。！？；、".indexOf(text.charAt(i + 1)) >= 0) continue;
            String phrase = text.substring(start, i + 1);
            if (phrase.startsWith("如果") || phrase.startsWith("假如") || phrase.startsWith("若")
                || phrase.startsWith("除非") || phrase.startsWith("只有")) continue;
            parts.add(phrase);
            start = i + 1;
            if (parts.size() == 3) break;
        }
        parts.add(text.substring(start));
        return parts;
    }

    private static final java.util.regex.Pattern PROTECTED_TEXT = java.util.regex.Pattern.compile(
        "[\\p{N}零〇幺壹贰叁肆伍陆柒捌玖拾‘’“”《》（）()]|[一二三四五六七八九十百千万亿]+[元角分年月日时号栋楼室吨]"
            + "|户号|号码|电话|地址|小区|单元|街道|路口|金额|余额|欠费|验证码|身份证|缴费记录");

    /**
     * 追加新增文本，返回可以立即发送的完整句子列表（可能为 0 到 N 个）。
     */
    public List<String> append(String delta) {
        List<String> out = new ArrayList<>();
        if (delta == null || delta.isEmpty()) {
            return out;
        }
        buffer.append(delta);
        while (true) {
            int cut = findCutIndex();
            if (cut < 0) {
                break;
            }
            String sentence = buffer.substring(0, cut + 1).trim();
            buffer.delete(0, cut + 1);
            if (!sentence.isEmpty()) {
                out.add(sentence);
                firstSegment = false;
            }
        }
        return out;
    }

    /**
     * LLM 流结束时调用，返回缓冲区残留（若有）。
     */
    public String drain() {
        String rest = buffer.toString().trim();
        buffer.setLength(0);
        return rest.isEmpty() ? null : rest;
    }

    private int findCutIndex() {
        int len = buffer.length();
        if (len < MIN_LENGTH) {
            return -1;
        }
        for (int i = 0; i < len; i++) {
            char c = buffer.charAt(i);
            if (PRIMARY_STOPS.indexOf(c) >= 0 && i + 1 >= MIN_LENGTH) {
                return i;
            }
        }
        int softMax = firstSegment ? FIRST_SOFT_MAX : FOLLOWUP_SOFT_MAX;
        int hardMax = firstSegment ? FIRST_HARD_MAX : FOLLOWUP_HARD_MAX;
        if (len >= softMax) {
            for (int i = softMax - 1; i < len; i++) {
                char c = buffer.charAt(i);
                if (SECONDARY_STOPS.indexOf(c) >= 0) {
                    return i;
                }
            }
        }
        if (len >= hardMax) {
            return hardMax - 1;
        }
        return -1;
    }
}
