package org.dromara.ai.service.model;

import java.util.regex.Pattern;

/** Conservative hints for skipping work, never for deciding or committing a business action. */
public final class GuidedTurnRouting {
    private static final Pattern KNOWLEDGE_REQUEST = Pattern.compile(
        "怎么|如何|怎么办理|带什么|需要什么|什么材料|在哪里|在哪儿|哪办理|哪交|哪缴|哪里交|哪里办|"
            + "多少|几点|什么时候|何时|为什么|怎么办|能不能|可不可以|吗|么|[?？]");
    private static final Pattern PROCEDURE = Pattern.compile(
        "^(?:您好|你好|请问|我想问一下|我想问|想问一下|我想咨询|麻烦问一下|麻烦问下|请教一下|请教)*[，,、\\s]*"
            + ".{0,16}(?:怎么办理|怎么申请|如何办理|需要什么材料|带什么(?:材料)?|怎么交|在哪里办|在哪办|如何缴纳)"
            + "[。！？!?\\s]*$");
    private static final Pattern LIVE_QUERY = Pattern.compile(
        "(?:查(?:一下|一查|下)?|查询|看看|核查|核实).{0,16}"
            + "|(?:什么时候|几点|何时).{0,8}|多少钱");
    private static final Pattern CORRECTION = Pattern.compile(
        "(?:说错|记错|改成|更正|不是|不对).{0,30}(?:号楼|栋|单元|小区|门牌|室|地址|电话|手机号)");
    private static final Pattern FIELD_ANSWER = Pattern.compile(
        "^(?:(?:嗯|呃|啊)[，,、\\s]*)*(?:(?:联系)?(?:地址|位置|地点|小区(?:名称)?|联系人|姓名|持续时间|发生时间)"
            + "(?:是|在|叫|[：:])[\\p{IsHan}A-Za-z0-9 -]{1,48}"
            + "|[\\p{IsHan}A-Za-z0-9]{2,20}(?:小区|花园|广场|超市|公园|路口)(?:附近|旁边|对面|门口)?"
            + "|(?:第)?[0-9一二三四五六七八九十百零〇]+(?:号楼|栋|单元|号|室)"
            + "(?:[0-9一二三四五六七八九十百零〇]+(?:单元|号|室))*"
            + "|(?:已经|大概|有)?[0-9一二三四五六七八九十半]+(?:分钟|个?小时|天|个?月)(?:了)?)"
            + "[。！!\\s]*$");
    private static final Pattern ACKNOWLEDGEMENT = Pattern.compile(
        "^(?:(?:嗯|啊|哦|好(?:的)?|对(?:的)?|是(?:的)?)[，,。！!\\s]*)+$");
    private static final Pattern BUSINESS_SHIFT = Pattern.compile(
        "投诉|举报|人工|转接|取消|不登记|不要登记|受伤|不舒服|身体不适|中毒|污染|触电|淹|塌陷|"
            + "影响通行|井盖.{0,3}(?:没|丢|缺)");
    private static final Pattern STANDALONE_LANDMARK = Pattern.compile(
        "^(?:在|就在)?[\\p{IsHan}A-Za-z0-9]{2,32}(?:附近|旁边|对面|门口)[。！!\\s]*$");
    private static final Pattern STANDALONE_AREA = Pattern.compile(
        "^(?:属于|是在|就是|在|是)?[\\p{IsHan}A-Za-z0-9]{1,16}(?:区|片区)(?:啊|呀|吧)?[。！!\\s]*$");
    private static final Pattern SHORT_COLLECT_ANSWER = Pattern.compile(
        "^[\\p{IsHan}A-Za-z0-9 ，,、]{1,24}[。！!\\s]*$");

    private GuidedTurnRouting() {
    }

    public static boolean isFaqAnswer(String text, GuidedTurnDecision decision) {
        if (decision == null || text == null || decision.reply() == null || decision.reply().isBlank()
            || decision.action() != GuidedTurnDecision.Action.CHAT && decision.action() != GuidedTurnDecision.Action.CHECK_MORE
            || decision.askingField() != null && !decision.askingField().isBlank()
            || decision.capabilityId() != null && !decision.capabilityId().isBlank()
            || decision.reply().strip().matches("(?s).*[？?]$")) return false;
        return !text.matches("(?s).*[0-9]{7,}.*") && !decision.reply().matches("(?s).*[0-9]{7,}.*")
            && (KNOWLEDGE_REQUEST.matcher(text).find() || PROCEDURE.matcher(text).matches()
                || text.matches("(?s).*(?:请教|想了解|有哪些|什么|哪种|能否|是否|怎样|哪里|有何).*"));
    }

    public enum Path { MODEL_NO_KNOWLEDGE, KNOWLEDGE_RETRIEVAL, PROCEDURE, LIVE_QUERY }

    public static boolean isLiveQuery(String speech) {
        return speech != null && LIVE_QUERY.matcher(speech.strip()).find();
    }

    public static Path select(String speech, boolean collecting) {
        if (speech == null) return Path.KNOWLEDGE_RETRIEVAL;
        String text = speech.strip();
        if (isLiveQuery(text)) return Path.LIVE_QUERY;
        if (PROCEDURE.matcher(text).matches()) return Path.PROCEDURE;
        if (ACKNOWLEDGEMENT.matcher(text).matches()) return Path.MODEL_NO_KNOWLEDGE;
        if (collecting && !KNOWLEDGE_REQUEST.matcher(text).find() && !BUSINESS_SHIFT.matcher(text).find()
            && (FIELD_ANSWER.matcher(text).matches() || CORRECTION.matcher(text).find()
                || SHORT_COLLECT_ANSWER.matcher(text).matches())) {
            return Path.MODEL_NO_KNOWLEDGE;
        }
        return Path.KNOWLEDGE_RETRIEVAL;
    }

    public static boolean skipCapabilityForStandaloneSpeech(String speech) {
        if (speech == null) return false;
        String text = speech.strip();
        return ACKNOWLEDGEMENT.matcher(text).matches() || PROCEDURE.matcher(text).matches();
    }

    /** 仅用于严格模式知识未命中时直接播兜底，避免把报修、查询、投诉当成知识库没有。 */
    public static boolean allowsStrictKnowledgeFallback(String speech) {
        if (speech == null) return false;
        String text = speech.strip();
        if (text.isEmpty() || isLiveQuery(text) || BUSINESS_SHIFT.matcher(text).find()) return false;
        if (text.contains("怎么办")) return false;
        if (PROCEDURE.matcher(text).matches()) return true;
        return KNOWLEDGE_REQUEST.matcher(text).find()
            || text.matches("(?s).*(?:请教|想了解|有哪些|什么|哪种|能否|是否|怎样|哪里|有何).*");
    }

    static boolean isOnlyLandmark(String speech) {
        return speech != null && !KNOWLEDGE_REQUEST.matcher(speech).find()
            && !BUSINESS_SHIFT.matcher(speech).find()
            && !CORRECTION.matcher(speech).find()
            && !speech.matches(".*(?:想去|要去|请去|能去|找不到|不知道|不在).*")
            && STANDALONE_LANDMARK.matcher(speech.strip()).matches();
    }

    public static boolean answersSpokenLocation(String speech, String previousReply) {
        if (speech == null || !GuidedIntake.asksLocation(previousReply)) return false;
        String text = speech.strip();
        if (text.matches("(?s).*(?:投诉|举报|人工|转接|取消|吗|么|[?？]).*")) return false;
        return answersLocationQuestion(speech, previousReply) || SHORT_COLLECT_ANSWER.matcher(text).matches();
    }

    public static boolean answersLocationQuestion(String speech, String previousReply) {
        if (speech == null || !GuidedIntake.asksLocation(previousReply)) return false;
        String text = speech.strip().replaceFirst("^(?:嗯|呃|啊)[，,、\\s]*", "");
        if (KNOWLEDGE_REQUEST.matcher(text).find() || BUSINESS_SHIFT.matcher(text).find()
            || text.matches(".*(?:查|核实|核查|问|登记|查询|想|咨询|了解).*")) return false;
        return FIELD_ANSWER.matcher(text).matches() || isOnlyLandmark(text) || STANDALONE_AREA.matcher(text).matches()
            || text.matches("[\\p{IsHan}A-Za-z0-9]{2,32}(?:小区|花园|社区|苑|村|街|路)[\\p{IsHan}A-Za-z0-9号栋室单元\\s-]{0,28}[。！!]*");
    }
}
