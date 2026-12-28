package org.dromara.ai.service;

import org.dromara.common.core.utils.StringUtils;

import java.util.regex.Pattern;

/**
 * 实时 TTS 缓存资格：只复用固定话术和公开答复，客户当通填入的具体值不入库。
 */
final class RealtimeTtsCachePolicy {

    private static final Pattern CUSTOMER_DIGITS = Pattern.compile("[0-9０-９]{2,}");
    private static final Pattern CUSTOMER_ECHO = Pattern.compile("您反映|您说的|您刚才|您家|刚才登记");
    private static final Pattern LOCATION_VALUE = Pattern.compile("号楼|单元|门牌号?[0-9０-９一二三四五六七八九十]|[0-9０-９]+室");
    private static final Pattern OPENING = Pattern.compile("您好|欢迎|智能体助手|请说出您的业务诉求");
    private static final Pattern PROMPT = Pattern.compile(
        "^(请问|请说|请提供|请报|请您|请确认|方便)|请说出|请问");
    private static final Pattern CLOSING = Pattern.compile(
        "信息已保存|信息已提交|已记录您确认|已为您登记|感谢您的来电|再见|正在为您转接|转人工|还有其他需要帮助|暂时无法");

    private RealtimeTtsCachePolicy() {
    }

    static boolean cacheable(String text) {
        String value = normalize(text);
        if (value == null || hasCustomerPayload(value)) {
            return false;
        }
        return isOpening(value) || isPrompt(value) || isClosing(value) || isPublicAnswer(value);
    }

    static boolean reusable(String text) {
        String value = normalize(text);
        return value != null && !hasCustomerPayload(value);
    }

    static boolean hasCustomerPayload(String text) {
        String value = normalize(text);
        if (value == null) {
            return false;
        }
        return value.contains("请核对")
            || value.contains("电话尾号")
            || value.contains("位置线索")
            || CUSTOMER_DIGITS.matcher(value).find();
    }

    private static boolean isOpening(String text) {
        return OPENING.matcher(text).find();
    }

    private static boolean isPrompt(String text) {
        return PROMPT.matcher(text).find();
    }

    private static boolean isClosing(String text) {
        return CLOSING.matcher(text).find();
    }

    private static boolean isPublicAnswer(String text) {
        return text.length() >= 8
            && !CUSTOMER_ECHO.matcher(text).find()
            && !LOCATION_VALUE.matcher(text).find();
    }

    private static String normalize(String text) {
        if (StringUtils.isBlank(text)) {
            return null;
        }
        return text.strip();
    }
}
