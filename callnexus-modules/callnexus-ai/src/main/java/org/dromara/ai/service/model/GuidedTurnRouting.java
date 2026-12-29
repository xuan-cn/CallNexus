package org.dromara.ai.service.model;

import java.util.regex.Pattern;

/** Conservative hints for skipping work, never for deciding or committing a business action. */
public final class GuidedTurnRouting {
    private static final Pattern KNOWLEDGE_REQUEST = Pattern.compile(
        "怎么|如何|怎么办理|带什么|需要什么|什么材料|在哪里|在哪儿|哪办理|哪交|哪缴|哪里交|哪里办|"
            + "多少|几点|什么时候|何时|为什么|怎么办|能不能|可不可以|吗|么|[?？]");
    private static final Pattern PROCEDURE = Pattern.compile(
        "^(?:您好|你好|请问|我想问一下|我想问|想问一下|我想咨询|麻烦问一下|麻烦问下|请教一下|请教)*[，,、\\s]*"
            + "[\\p{IsHan}A-Za-z0-9]{0,16}"
            + "(?:怎么办理|怎么申请|如何办理|如何申请|怎么交|在哪里交|在哪交|如何缴纳|"
            + "需要什么材料|需要带什么|带什么材料|带什么|去哪里办|在哪办)"
            + "[。！？!?\\s]*$");
    private static final Pattern LIVE_QUERY = Pattern.compile(
        "(?:查(?:一下|一查|下)?|查询|看看|核查|核实).{0,12}(?:余额|账单|欠费|费用|记录|进度|状态|公告|明细)"
            + "|(?:什么时候|几点|何时)(?:恢复|开通|处理)");
    private static final Pattern OTHER_REQUEST = Pattern.compile(
        "余额|账单|明细|记录|进度|公告|投诉|转人工|人工服务");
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
            + "影响通行|紧急|危险");
    private static final Pattern STANDALONE_LANDMARK = Pattern.compile(
        "^(?:在|就在)?[\\p{IsHan}A-Za-z0-9]{2,32}(?:附近|旁边|对面|门口)[。！!\\s]*$");
    private static final Pattern STANDALONE_AREA = Pattern.compile(
        "^(?:属于|是在|就是|在|是)?[\\p{IsHan}A-Za-z0-9]{1,16}(?:区|片区)(?:啊|呀|吧)?[。！!\\s]*$");

    private GuidedTurnRouting() {
    }

    // Only suppress retrieval for an answer to an actual question. Never choose the business action here.
    public static boolean answersIntakeQuestion(String speech, String previous) {
        if (speech == null || previous == null || speech.length() > 64) return false;
        String answer = speech.strip().replaceFirst("[。！!\\s]+$", "");
        if (answer.isBlank() || KNOWLEDGE_REQUEST.matcher(answer).find() || BUSINESS_SHIFT.matcher(answer).find()
            || OTHER_REQUEST.matcher(answer).find()
            || answer.matches(".*(?:咨询|想问|费用|收费|政策|办理|查询|是否|能否|材料|规定|价格|发票|过户|哪里|为啥|怎样|需要|核查).*")) return false;
        String prompt = previous.strip().replaceFirst("。+$", "");
        String question = prompt.substring(prompt.lastIndexOf('。') + 1);
        if (!question.matches(".*(?:请问|请说|请报|请提供|请补充|方便|[？?]).*")) return false;
        if (answer.matches("(?:不清楚|不知道|不太清楚|不确定|没注意|记不清了?)")) return true;
        if (answersLocationQuestion(answer, question)) return true;
        if (question.matches(".*(?:回拨|电话|号码|联系方式).*")
            && answer.matches("(?:[0-9零〇一二三四五六七八九幺 -]{3,22}|(?:就)?用(?:这个|当前|来电|本机)(?:号码|电话)?(?:就行)?)")) return true;
        if (question.matches(".*(?:称呼|姓名|联系人|贵姓).*")
            && answer.matches("(?:我叫|我姓|叫我)?[\\p{IsHan}]{1,4}(?:先生|女士)?")) return true;
        return question.matches(".*(?:楼栋|楼号|栋楼|几栋|号楼|几楼|单元|室号|门牌|房号|房间号|几室|地址).*")
            && answer.matches("(?:在|是)?[0-9零〇一二三四五六七八九十百幺栋号楼单元层室、，, -]{1,32}");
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

    public static Path select(String speech, boolean collecting) {
        if (speech == null) return Path.KNOWLEDGE_RETRIEVAL;
        String text = speech.strip();
        if (LIVE_QUERY.matcher(text).find()) return Path.LIVE_QUERY;
        if (PROCEDURE.matcher(text).matches()) return Path.PROCEDURE;
        if (ACKNOWLEDGEMENT.matcher(text).matches()) return Path.MODEL_NO_KNOWLEDGE;
        if (collecting && !KNOWLEDGE_REQUEST.matcher(text).find() && !BUSINESS_SHIFT.matcher(text).find()
            && (FIELD_ANSWER.matcher(text).matches() || CORRECTION.matcher(text).find())) {
            return Path.MODEL_NO_KNOWLEDGE;
        }
        return Path.KNOWLEDGE_RETRIEVAL;
    }

    public static boolean skipCapabilityForStandaloneSpeech(String speech) {
        if (speech == null) return false;
        String text = speech.strip();
        return ACKNOWLEDGEMENT.matcher(text).matches() || PROCEDURE.matcher(text).matches();
    }

    static boolean isOnlyLandmark(String speech) {
        return speech != null && !KNOWLEDGE_REQUEST.matcher(speech).find()
            && !BUSINESS_SHIFT.matcher(speech).find()
            && !CORRECTION.matcher(speech).find()
            && !speech.matches(".*(?:想去|要去|请去|能去|找不到|不知道|不在).*")
            && STANDALONE_LANDMARK.matcher(speech.strip()).matches();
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
