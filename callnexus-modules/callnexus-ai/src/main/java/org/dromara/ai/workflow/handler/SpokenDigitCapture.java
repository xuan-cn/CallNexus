package org.dromara.ai.workflow.handler;

import java.util.Set;
import java.util.regex.Pattern;

public final class SpokenDigitCapture {
    public static final String TYPE = "SPOKEN_DIGITS";
    public static final String STATUS = "WAITING_SPOKEN_DIGITS";
    private static final String CHINESE = "零一二三四五六七八九";
    private static final Set<String> YES = Set.of("对", "对的", "确认", "正确", "是", "是的", "没错", "没问题");
    private static final Pattern AFFIRMATIONS = Pattern.compile("(?:对的?|是的?|确认|正确|没错|没问题)+");
    private static final Set<String> NO = Set.of("不对", "错了", "不是", "有误", "重说", "说错了");
    private static final Set<String> FILLERS = Set.of("嗯", "啊", "哦", "好", "好的");
    private static final Pattern NUMBER_FILLERS = Pattern.compile("等(?:我)?一(?:下|会儿?)|稍等一(?:下|会儿?)|我说一遍|我再说一遍");

    private SpokenDigitCapture() {}

    public record State(String confirmed, String pending, int retries) {
        public static State empty() { return new State("", "", 0); }
    }

    public record Result(State state, String branch, String digits, String prompt) {}

    public static String firstPrompt(int length) {
        return "请说出" + length + "位数字，可以分段说。";
    }

    public static Result accept(State state, int length, String utterance) {
        String normalized = utterance == null ? "" : utterance.replaceAll("[\\s\\p{P}]", "");
        String confirmed = state.confirmed();
        String pending = state.pending();
        boolean whole = confirmed.length() + pending.length() == length;
        if (whole) {
            if (AFFIRMATIONS.matcher(normalized).matches()) {
                return new Result(state, "SUCCESS", confirmed + pending, null);
            }
            if (NO.contains(normalized)) {
                return retry(new State("", "", state.retries()), "请重新说完整数字，可以分段说。");
            }
            return retry(state, confirmPrompt(confirmed + pending));
        }
        if (YES.contains(normalized) || FILLERS.contains(normalized)) {
            return new Result(state, null, null, "您继续。");
        }
        if (!pending.isEmpty() && NO.contains(normalized)) {
            return retry(new State(confirmed, "", state.retries()), "请重新说刚才这一段。");
        }
        String accumulated = confirmed + pending;
        String digits = extractDigits(NUMBER_FILLERS.matcher(normalized).replaceAll(""));
        if (digits.isEmpty() || digits.length() > length - accumulated.length()) {
            return retry(state, "没听清，请说剩下的" + (length - accumulated.length()) + "位数字。");
        }
        return new Result(new State(accumulated, digits, 0), null, null,
            accumulated.length() + digits.length() == length ? confirmPrompt(accumulated + digits) : "您继续。");
    }

    private static Result retry(State state, String prompt) {
        var next = new State(state.confirmed(), state.pending(), state.retries() + 1);
        return next.retries() >= 3 ? new Result(next, "TIMEOUT", null, null) : new Result(next, null, null, prompt);
    }

    private static String confirmPrompt(String digits) {
        var spoken = new java.util.StringJoiner("、");
        for (int i = 0; i < digits.length(); i++) spoken.add(String.valueOf(CHINESE.charAt(digits.charAt(i) - '0')));
        return "完整数字是" + spoken + "，对吗？";
    }

    private static String extractDigits(String text) {
        var digits = new StringBuilder();
        for (char c : text.toCharArray()) {
            if (c >= '0' && c <= '9') digits.append(c);
            else if (c >= '０' && c <= '９') digits.append(c - '０');
            else if (c == '〇') digits.append('0');
            else if (c == '幺') digits.append('1');
            else if (c == '两') digits.append('2');
            else if (CHINESE.indexOf(c) >= 0) digits.append(CHINESE.indexOf(c));
        }
        return digits.toString();
    }
}
