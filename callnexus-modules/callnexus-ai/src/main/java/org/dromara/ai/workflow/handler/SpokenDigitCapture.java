package org.dromara.ai.workflow.handler;

import com.fasterxml.jackson.databind.JsonNode;
import org.dromara.ai.workflow.AiDialogueUnderstandingService;
import org.dromara.common.core.exception.ServiceException;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;

public final class SpokenDigitCapture {
    public static final String TYPE = "SPOKEN_DIGITS";
    public static final String STATUS = "WAITING_SPOKEN_DIGITS";
    private static final String DIGITS_TOKEN = "{{digits}}";
    private static final String DIGIT_COUNT_TOKEN = "{{digitCount}}";
    private static final String DEFAULT_COLLECTION_PROMPT = "好的，请说出您的{{digitCount}}位户号，可以分段说。";
    private static final String DEFAULT_CONFIRMATION = "完整数字是{{digits}}，对吗？";
    private static final String CHINESE = "零一二三四五六七八九";
    private static final Set<String> YES = Set.of("对", "对的", "确认", "正确", "是", "是的", "没错", "没问题");
    private static final Pattern AFFIRMATIONS = Pattern.compile("(?:对的?|是的?|确认|正确|没错|没问题)+");
    private static final Pattern CORRECTION = Pattern.compile("不对|不是|不正确|不确认|不确定|没听清|错了|有误|重说|更正|改成|最后一位");
    private static final Pattern FILLER_ONLY = Pattern.compile("(?:嗯|啊|哦|呃|额|唔|好|好的)+");
    private static final double MIN_SEMANTIC_CONFIDENCE = 0.90;
    private static final Set<String> NO = Set.of("不对", "错了", "不是", "有误", "重说", "说错了");
    private static final Set<String> FILLERS = Set.of("嗯", "啊", "哦", "好", "好的");
    private static final Pattern NUMBER_FILLERS = Pattern.compile("等(?:我)?一(?:下|会儿?)|稍等一(?:下|会儿?)|我说一遍|我再说一遍");

    private SpokenDigitCapture() {}

    public record State(String confirmed, String pending, int retries) {
        public static State empty() { return new State("", "", 0); }
    }

    public record Result(State state, String branch, String digits, String prompt) {}

    public static String firstPrompt(JsonNode config, int length) {
        JsonNode value = config.path("collectionPrompt");
        if (value.isMissingNode() || value.isNull() || (value.isTextual() && value.asText().isBlank())) {
            return DEFAULT_COLLECTION_PROMPT.replace(DIGIT_COUNT_TOKEN, Integer.toString(length));
        }
        if (!value.isTextual() || value.asText().strip().length() > 200) {
            throw new ServiceException("开始采集话术必须为文本，最多 200 字");
        }
        return value.asText().strip().replace(DIGIT_COUNT_TOKEN, Integer.toString(length));
    }

    public static Result accept(State state, int length, String utterance) {
        return accept(state, length, utterance, DEFAULT_CONFIRMATION);
    }

    public static String confirmationTemplate(JsonNode config) {
        JsonNode value = config.path("confirmationPrompt");
        if (value.isMissingNode() || value.isNull() || (value.isTextual() && value.asText().isBlank())) {
            return DEFAULT_CONFIRMATION;
        }
        String template = value.asText().strip();
        int token = template.indexOf(DIGITS_TOKEN);
        if (!value.isTextual() || template.length() > 200 || token < 0 || token != template.lastIndexOf(DIGITS_TOKEN)) {
            throw new ServiceException("整串确认话术最多 200 字，且必须包含一次 {{digits}}");
        }
        return template;
    }

    public static Result accept(State state, int length, String utterance, String confirmationTemplate) {
        return accept(state, length, utterance, confirmationTemplate, Set.of());
    }

    public static Set<String> extraConfirmations(JsonNode config) {
        JsonNode value = config.path("confirmationPhrases");
        if (value.isMissingNode() || value.isNull()) return Set.of();
        if (!value.isTextual() || value.asText().length() > 1000) {
            throw new ServiceException("补充确认词必须为文本，最多 1000 字，每行一句");
        }
        var phrases = new HashSet<String>();
        for (String raw : value.asText().split("\\R")) {
            String phrase = normalize(raw);
            if (phrase.isEmpty()) continue;
            if (phrase.length() > 40 || CORRECTION.matcher(phrase).find()
                || NO.contains(phrase) || raw.contains("？") || raw.contains("?")
                || phrase.codePoints().anyMatch(Character::isDigit)) {
                throw new ServiceException("补充确认词每句最多 40 字，不能填写疑问、否定、更正或带数字的话术");
            }
            phrases.add(phrase);
        }
        return Set.copyOf(phrases);
    }

    public static Result accept(State state, int length, String utterance, String confirmationTemplate, Set<String> extraConfirmations) {
        return accept(state, length, utterance, confirmationTemplate, extraConfirmations, ignored -> false);
    }

    public static Result accept(State state, int length, String utterance, String confirmationTemplate,
                                Set<String> extraConfirmations, Predicate<String> semanticConfirmation) {
        String normalized = normalize(utterance);
        String confirmed = state.confirmed();
        String pending = state.pending();
        boolean whole = confirmed.length() + pending.length() == length;
        if (whole) {
            if (AFFIRMATIONS.matcher(normalized).matches()
                || (extraConfirmations.contains(normalized) && !CORRECTION.matcher(normalized).find())) {
                return new Result(state, "SUCCESS", confirmed + pending, null);
            }
            if (NO.contains(normalized)) {
                return retry(new State("", "", state.retries()), "请重新说完整数字，可以分段说。");
            }
            if (semanticEligible(utterance, normalized) && semanticConfirmation.test(utterance.strip())) {
                return new Result(state, "SUCCESS", confirmed + pending, null);
            }
            return retry(state, confirmPrompt(confirmed + pending, confirmationTemplate));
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
            accumulated.length() + digits.length() == length ? confirmPrompt(accumulated + digits, confirmationTemplate) : "您继续。");
    }

    private static boolean semanticEligible(String utterance, String normalized) {
        return !normalized.isEmpty() && utterance.strip().length() <= 200
            && !FILLER_ONLY.matcher(normalized).matches() && !CORRECTION.matcher(normalized).find()
            && !utterance.contains("?") && !utterance.contains("？") && extractDigits(normalized).isEmpty();
    }

    public static boolean explicitlyConfirmed(String input, AiDialogueUnderstandingService.Decision decision) {
        return decision != null && "CONFIRM".equals(decision.kind()) && Double.isFinite(decision.confidence())
            && decision.confidence() >= MIN_SEMANTIC_CONFIDENCE && decision.confidence() <= 1
            && decision.evidence() != null && !decision.evidence().isBlank() && input.contains(decision.evidence());
    }

    private static String normalize(String utterance) {
        return utterance == null ? "" : utterance.replaceAll("[\\s\\p{P}]", "");
    }

    private static Result retry(State state, String prompt) {
        var next = new State(state.confirmed(), state.pending(), state.retries() + 1);
        return next.retries() >= 3 ? new Result(next, "TIMEOUT", null, null) : new Result(next, null, null, prompt);
    }

    private static String confirmPrompt(String digits, String template) {
        var spoken = new java.util.StringJoiner("、");
        for (int i = 0; i < digits.length(); i++) spoken.add(String.valueOf(CHINESE.charAt(digits.charAt(i) - '0')));
        return template.replace(DIGITS_TOKEN, spoken.toString());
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
