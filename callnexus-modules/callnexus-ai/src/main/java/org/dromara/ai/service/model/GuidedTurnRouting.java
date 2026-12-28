package org.dromara.ai.service.model;

import java.util.regex.Pattern;

/** Conservative hints for skipping work, never for deciding or committing a business action. */
public final class GuidedTurnRouting {
    private static final Pattern KNOWLEDGE_REQUEST = Pattern.compile(
        "怎么|如何|怎么办理|带什么|需要什么|什么材料|在哪里|在哪儿|哪办理|哪交|哪缴|哪里交|哪里办|"
            + "多少|几点|什么时候|何时|为什么|怎么办|能不能|可不可以|吗|么|[?？]");
    private static final Pattern PROCEDURE = Pattern.compile(
        "^(?:您好|你好|请问|我想问一下|我想问|想问一下|我想咨询|麻烦问一下|麻烦问下|请教一下|请教)*[，,、\\s]*"
            + "(?:(?:水费|缴费)(?:怎么交|在哪里交|在哪交|如何缴纳)"
            + "|(?:过户|报装|新装|接水|移表)(?:怎么办理|怎么申请|如何办理|需要什么材料|(?:需要|要)?带什么(?:材料)?|去哪里办))"
            + "[。！？!?\\s]*$");
    private static final Pattern LIVE_QUERY = Pattern.compile(
        "(?:查(?:一下|一查|下)?|查询|看看|核查|核实).{0,12}(?:欠费|余额|账单|水费|停水|来水)"
            + "|(?:什么时候|几点|何时)(?:来水|恢复供水|恢复)|(?:欠了|还欠|欠费|水费)(?:多少|多少钱)");
    private static final Pattern LEAK = Pattern.compile("漏水|渗水|爆管|跑水|水管.{0,5}(?:漏了|破了|爆了)");
    private static final Pattern OTHER_REQUEST = Pattern.compile(
        "余额|预存|用水量|用水记录|用水信息|多少吨|缴费记录|交费记录|欠费|账单|停水公告|用水明细|抄表记录|工单进度|投诉|转人工|人工服务");
    private static final Pattern NO_WATER = Pattern.compile("没水|无水|停水|不出水");
    private static final Pattern REQUIRES_PAYEE = Pattern.compile(
        "(?:已确认|已经确认|需先确认|必须确认).{0,18}(?:缴|交).{0,8}供水公司|尚未确认.{0,8}缴费对象");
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
            + "影响通行|井盖.{0,3}(?:没|丢|缺)|报修|漏水|没水|没来水|停水|欠费");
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
            || answer.matches(".*(?:咨询|想问|费用|收费|政策|办理|查询|是否|能否|材料|规定|价格|水价|发票|过户|哪里|为啥|怎样|需要|核查).*")) return false;
        String prompt = previous.strip().replaceFirst("。+$", "");
        String question = prompt.substring(prompt.lastIndexOf('。') + 1);
        if (!question.matches(".*(?:请问|请说|请报|请提供|请补充|方便|[？?]).*")) return false;
        if (answer.matches("(?:不清楚|不知道|不太清楚|不确定|没注意|记不清了?)")) return true;
        if (answersLocationQuestion(answer, question)) return true;
        if (question.matches(".*(?:回拨|电话|号码|联系方式).*")
            && answer.matches("(?:[0-9零〇一二三四五六七八九幺 -]{3,22}|(?:就)?用(?:这个|当前|来电|本机)(?:号码|电话)?(?:就行)?)")) return true;
        if (question.matches(".*(?:称呼|姓名|联系人|贵姓).*")
            && answer.matches("(?:我叫|我姓|叫我)?[\\p{IsHan}]{1,4}(?:先生|女士)?")) return true;
        if (question.matches(".*(?:楼栋|楼号|栋楼|几栋|号楼|几楼|单元|室号|门牌|房号|房间号|几室|地址).*")
            && answer.matches("(?:在|是)?[0-9零〇一二三四五六七八九十百幺栋号楼单元层室、，, -]{1,32}")) return true;
        if (question.matches(".*(?:物业|水费.*交给|缴费对象).*")
            && answer.matches("(?:我家|我们)?(?:是|直接)?(?:交给|交到|给|在)?(?:小区物业|物业公司|物业|供水公司|自来水公司|水务公司)(?:交的|的|交|缴费)?")) return true;
        return question.matches(".*(?:室内|室外|表前|表后|影响范围|哪里|位置).*")
            && answer.matches("(?:就在|是在|是|在)?(?:厨房|卫生间|室内|室外|表前|表后|家里|楼道|只有我家|整个小区)(?:里面|里|的)?");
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

    /** Exclude unrelated tools, not the model: the administrator still controls the next question. */
    public static boolean leakReport(String speech) {
        return speech != null && LEAK.matcher(speech).find() && !OTHER_REQUEST.matcher(speech).find()
            && !speech.matches("(?s).*(?:没有|不是|并未|没|不)(?:发现|发生)?(?:漏水|渗水|爆管|跑水).*");
    }

    public static boolean needsPayeeCheck(String speech, boolean firstTurn, String guidance) {
        if (!firstTurn || speech == null || guidance == null || !NO_WATER.matcher(speech).find()
            || OTHER_REQUEST.matcher(speech).find()
            || !REQUIRES_PAYEE.matcher(guidance).find()) return false;
        return !speech.matches("(?s).*(?:缴|交|付).{0,8}供水公司.*")
            || speech.matches("(?s).*(?:不确定|不知道|不是|没有|物业).*");
    }

    public static boolean handlesLeak(GuidedTurnDecision.Capability capability) {
        String name = capability.name() == null ? "" : capability.name();
        if (name.contains("报修") || name.contains("维修") || LEAK.matcher(name).find()) return true;
        String guidance = capability.triggerGuidance();
        if (guidance == null) return false;
        String positive = guidance.split("不调用|不适用|不触发|排除条件|不得调用|禁止调用", 2)[0];
        for (String clause : positive.split("[。！？\\n]")) {
            if (LEAK.matcher(clause).find() && !clause.matches(".*(?:不用于|不要|不能|排除|不包括|不含).*")) return true;
        }
        return false;
    }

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
