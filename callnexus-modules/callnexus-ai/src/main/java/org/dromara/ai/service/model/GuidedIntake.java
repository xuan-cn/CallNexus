package org.dromara.ai.service.model;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

public final class GuidedIntake {
    public static final long DRAFT_POLICY_ID = -1L;
    private static final Pattern CONFIRMATION = Pattern.compile(
        "(?:嗯|啊|哦)*(?:确认登记|可以登记|信息正确|都正确|正确(?:的)?|没问题|没错|好(?:的)?|是(?:的)?|确认|对(?:的)?)+");
    private static final Pattern SPEECH_SEPARATORS = Pattern.compile("[\\p{P}\\s\\p{Zs}]+");
    private static final Pattern FILLER_ONLY = Pattern.compile("[嗯呃啊哦唔，、,.。！!\\s]+");
    private static final Set<String> CALLBACK_NAMES = Set.of("联系电话", "联系号码", "联系人电话", "联系人手机号", "联系手机",
        "联系方式", "手机号码", "手机", "手机号", "电话号码", "回电电话", "回电号码", "回访电话", "回访号码", "回拨号码", "报修电话");
    private static final Set<String> CALLBACK_CODES = Set.of("contactphone", "contactnumber", "contacttel", "contactmobile",
        "callbackphone", "callbacktel", "callbacknumber", "mobile", "phone");
    private static final Set<String> PREFERRED_CALLBACK_CODES = Set.of("callbackphone", "callbacktel", "callbacknumber");
    private static final Pattern USE_CALLER = Pattern.compile(
        "(?:嗯|啊|呃|就|用|是|打|打回|回拨|可以|好的|对)*(?:当前来电号码|来电号码|本机号码|这个(?:拨打的|打进来的)?(?:电话|号码|手机号|号)"
        + "|我(?:打过来|打进来)的(?:电话|号码))(?:就[行好](?:了)?|(?:就)?可以(?:了)?|吧|了|对)?");
    private static final Pattern CHANGE_CALLBACK = Pattern.compile(
        "(?:别|不要|不用|不能)(?:再)?(?:打|回拨|用)(?:当前来电(?:号码)?|这个(?:电话|号码|号)|本机号码)"
        + "|(?:这个|当前来电)(?:电话|号码|号)(?:打不通|不能回拨|不方便接)"
        + "|(?:回拨|回电|联系)(?:电话|号码)(?:要)?(?:换|改)(?:成|为|一个)?"
        + "|(?:换|改)个(?:电话|号码)(?:回拨|回电|联系)");
    private static final Pattern PHONE_NUMBER = Pattern.compile("\\+?[0-9]{7,15}");
    private static final Pattern SPOKEN_NUMBER = Pattern.compile(
        "(?:嗯|呃|啊)*\\s*(?:(?:联系电话|回电号码|回拨号码|电话号码|手机号|电话)(?:是|为)?[：:\\s]*)?(\\+?[0-9][0-9 \\t-]{0,24})[。！.!\\s]*");
    private static final Set<String> LOCATION_NAMES = Set.of("位置线索", "报修位置", "现场位置", "事发地点", "问题地点",
        "报修地址", "联系地址", "地址", "附近地标", "周边地标", "地标");
    private static final Set<String> LOCATION_DETAILS = Set.of("小区", "小区名称", "楼栋", "楼号", "单元", "单元号", "门牌", "门牌号",
        "房号", "具体地址", "详细地址", "所在区", "行政区", "所属片区", "片区", "区域");
    // Fault sentences need independent location evidence. Bare place names remain valid.
    private static final Pattern FAULT_CLAUSE = Pattern.compile("漏水|滴水|渗水|爆管|跑水|不出水|没水|停水|水压小|水管.{0,6}(?:破了|漏了|爆了)");
    private static final Pattern LOCATION_EVIDENCE = Pattern.compile(
        "[\\p{IsHan}A-Za-z0-9]{2,32}(?:小区|花园|新村|家属院|大厦|公寓|苑|街道|路口|广场|社区|街|路|巷|村)"
            + "|[0-9零〇一二三四五六七八九十百]+(?:号|栋|楼|幢|单元|室)");
    private static final Pattern FAULT_ONLY = Pattern.compile(
        "(?:客户反映|用户反映|在|我家|家里|家中|的|厨房|卫生间|洗手间|厕所|阳台|室内|屋里|水龙头|龙头|角阀|水管|管道|水表"
            + "|有点|有些|正在|一直|漏水|渗水|滴水|没水|停水|不出水|水压小|了|里|内|处){1,18}");
    private static final Pattern INTERNAL_NOTE = Pattern.compile(
        "(?:^|[，,；;。])\\s*(?:还?需(?:要)?|待)(?:进一步)?(?:确认|核实|询问|判断)[^，,。；;\\n]{0,60}"
            + "(?:受理范围|管理范围|缴费对象|缴费主体|表前表后)(?:以判断受理范围)?(?=[，,。；;\\n]|$)");
    private static final Pattern LANDMARK = Pattern.compile(
        "([\\p{IsHan}A-Za-z0-9]{2,32}(?:便民超市|超市|便利店|商场|广场|派出所|公交站|十字路口|学校|小学|中学|医院|公园|加油站))"
            + "(?:附近|旁边|对面|门口)?");
    private static final Pattern VAGUE_LANDMARK = Pattern.compile(
        "^(?:就|是|在|说的)*(?:有个|有一个|一个|那个|这个|刚才|刚刚|附近|不知道|前面|楼下).*");
    private final AiTicketTemplateContext template;
    private final Set<String> inferredFields;
    private final String callbackField;
    private final String defaultCallback;
    private final String locationField;
    private boolean rejectedLocation;
    public synchronized boolean rejectedLocation() { return rejectedLocation; }
    private String landmarkHint;
    private final LinkedHashMap<String, Object> values = new LinkedHashMap<>();
    private final Set<String> withdrawn = new java.util.HashSet<>();
    public synchronized boolean withdrawn(String code) { return withdrawn.contains(code); }
    private boolean active;
    private boolean awaitingConfirmation;
    private boolean saved;
    // Acknowledgement applies only to this snapshot. Final persistence is a separate transition.
    private ConfirmedFacts confirmed;
    private record ConfirmedFacts(Map<String, Object> values, String landmark, String title, String summary, String kind) {}

    private ConfirmedFacts facts() {
        return new ConfirmedFacts(Map.copyOf(values), landmarkHint, title, summary, ticketKind);
    }

    public synchronized boolean confirmForEnd() {
        if (!readyForReview()) return false;
        confirmed = facts();
        awaitingConfirmation = false;
        return true;
    }

    public synchronized boolean confirmedForEnd() {
        return confirmed != null && !saved && confirmed.equals(facts());
    }

    public synchronized boolean previouslyConfirmed() { return confirmed != null; }

    public synchronized boolean needsReconfirmation() {
        return confirmed != null && !saved && !confirmed.equals(facts());
    }
    private boolean defaultCallbackApplied;
    private boolean callbackDefaultRejected;
    private int callbackQuestions;
    private String title;
    private String summary;
    private String ticketKind;
    private Set<String> additionalConfirmations = Set.of();
    private final Set<String> shortReprompts = new java.util.HashSet<>();

    public GuidedIntake(AiTicketTemplateContext template) {
        this(template, Set.of());
    }

    public GuidedIntake(AiTicketTemplateContext template, Set<String> inferredFields) {
        this(template, inferredFields, null);
    }

    public GuidedIntake(AiTicketTemplateContext template, Set<String> inferredFields, String inboundCallerNumber) {
        this.template = template;
        this.inferredFields = Set.copyOf(inferredFields);
        var fields = template.fields().stream().filter(field -> "INPUT".equals(field.type()))
            .filter(field -> !this.inferredFields.contains(field.code()))
            .filter(field -> CALLBACK_NAMES.contains(field.name().strip())
                || CALLBACK_CODES.contains(field.code().replace("_", "").toLowerCase(java.util.Locale.ROOT))).toList();
        var preferred = fields.stream().filter(field -> PREFERRED_CALLBACK_CODES.contains(
            field.code().replace("_", "").toLowerCase(java.util.Locale.ROOT))).toList();
        this.callbackField = fields.size() == 1 ? fields.get(0).code() : preferred.size() == 1 ? preferred.get(0).code() : null;
        this.defaultCallback = callbackField == null ? null : normalizePhone(inboundCallerNumber);
        var locations = template.fields().stream().filter(field -> Set.of("INPUT", "TEXTAREA").contains(field.type()))
            .filter(field -> !this.inferredFields.contains(field.code()) && LOCATION_NAMES.contains(field.name().strip())).toList();
        var clue = locations.stream().filter(field -> Set.of("位置线索", "附近地标", "周边地标", "地标").contains(field.name().strip())).toList();
        this.locationField = clue.size() == 1 ? clue.get(0).code() : locations.size() == 1 ? locations.get(0).code() : null;
    }

    public AiTicketTemplateContext template() { return template; }
    public boolean hasInferredFields() { return !inferredFields.isEmpty(); }
    public List<AiTicketTemplateContext.Field> collectionFields() {
        return template.fields().stream().filter(field -> !inferredFields.contains(field.code())).toList();
    }
    public synchronized boolean active() { return active; }
    public synchronized boolean saved() { return saved; }
    public synchronized void markSaved() { saved = true; awaitingConfirmation = false; }
    public synchronized Map<String, Object> values() { return Map.copyOf(values); }
    public synchronized boolean confirms(String speech) {
        if (!awaitingConfirmation || speech == null || speech.length() > 128) return false;
        String normalized = SPEECH_SEPARATORS.matcher(speech).replaceAll("");
        return CONFIRMATION.matcher(normalized).matches() || additionalConfirmations.contains(normalized);
    }

    public synchronized boolean canEvaluateSemanticConfirmation(String speech, String previousReply) {
        return awaitingConfirmation && !saved && previousReply != null && previousReply.endsWith(confirmationSpeech())
            && semanticConfirmationEvidence(speech, speech);
    }

    public static boolean semanticConfirmationEvidence(String speech, String quote) {
        if (speech == null || quote == null || speech.length() > 128 || speech.matches("(?s).*[?？].*")) return false;
        String text = SPEECH_SEPARATORS.matcher(speech).replaceAll("");
        if (!text.equals(SPEECH_SEPARATORS.matcher(quote).replaceAll(""))) return false;
        String check = text.replace("没有问题", "同意").replace("没问题", "同意").replace("没错", "同意")
            .replace("没意见", "同意").replace("没毛病", "同意");
        return check.matches(".*(?:确认|正确|同意|可以登记|就按|照这个|照刚才|按刚才|都对|说得对|无误|妥当).*")
            && !check.matches("(?s).*(?:不|没|未|但|不过|可能|应该|大概|如果|改|换|取消|重新|等等|等一下|先别|人工|吗|么|[0-9]).*");
    }
    public void setAdditionalConfirmations(String phrases) { additionalConfirmations = parseConfirmations(phrases); }

    public static Set<String> parseConfirmations(String phrases) {
        if (phrases == null || phrases.isBlank()) return Set.of();
        var values = new java.util.LinkedHashSet<String>();
        for (String line : phrases.split("\\R")) {
            if (line.isBlank()) continue;
            String value = SPEECH_SEPARATORS.matcher(line).replaceAll("");
            if (value.isEmpty() || value.length() > 30 || line.matches(".*[？?].*")
                || value.matches(".*(?:不|没确认|有误|改|等一下|等等|但是|不过|取消|人工|吗|么).*")) {
                throw new IllegalArgumentException("请只填写明确的肯定整句，不含疑问、否定或更正：" + line);
            }
            values.add(value);
        }
        return Set.copyOf(values);
    }
    private final Map<String, Integer> questions = new java.util.HashMap<>();
    private String previousQuestion;
    private String previousField;

    public synchronized Map<String, Integer> questionCounts() { return Map.copyOf(questions); }

    // A null result requests manual review. Never invent an answer for a missing mandatory field.
    public synchronized String guardQuestion(String reply, String askingField, int limit) {
        if (!active || saved || confirmedForEnd() || awaitingConfirmation || reply == null || reply.isBlank()) return reply;
        String normalized = SPEECH_SEPARATORS.matcher(reply).replaceAll("");
        boolean repeated = normalized.equals(previousQuestion);
        String field = askingField == null ? "" : askingField.strip();
        if (field.isEmpty() && !repeated && !reply.matches("(?s).*(?:[？?]|请问|请提供|请说|请报|方便说).*")) return reply;
        if (!template.fieldMap().containsKey(field)) {
            String question = reply.substring(reply.lastIndexOf('。', reply.length() - 2) + 1);
            field = collectionFields().stream().filter(f -> f.name().equals(askingField) || question.contains(f.name()))
                .map(AiTicketTemplateContext.Field::code).findFirst().orElse(repeated ? previousField : "");
            if (field.isEmpty() && callbackField != null && asksCallback(reply)) field = callbackField;
        }
        String detail = addressDetail(reply, field);
        String key = detail != null ? detail : field.isEmpty() ? "@" + normalized : field;
        boolean blocked = (detail == null && values.containsKey(field)) || inferredFields.contains(field)
            || questions.getOrDefault(key, 0) >= limit;
        if (!blocked) {
            previousQuestion = normalized;
            previousField = field;
            questions.merge(key, 1, Integer::sum);
            return reply;
        }
        for (String code : missing()) {
            if (questions.getOrDefault(code, 0) >= limit) continue;
            previousField = code;
            questions.merge(code, 1, Integer::sum);
            String next = "请您补充一下" + template.fieldMap().get(code).name() + "。";
            previousQuestion = SPEECH_SEPARATORS.matcher(next).replaceAll("");
            return next;
        }
        return beginReview();
    }

    // One text field may hold several independently requested parts of an address.
    private String addressDetail(String question, String code) {
        var field = template.fieldMap().get(code);
        if (field == null || !Set.of("联系地址", "报修地址", "详细地址", "具体地址", "地址").contains(field.name().strip())
            || !(values.get(code) instanceof String address)) return null;
        if (question.matches(".*(?:楼栋|几栋|哪栋|几号楼|楼号).*") && !address.matches(".*(?:号楼|栋|幢).*")) return code + ":building";
        if (question.contains("单元") && !address.contains("单元")) return code + ":unit";
        if (question.matches(".*(?:门牌|房号|几室|室号).*") && !address.matches(".*(?:门牌|房号|[0-9]室).*")) return code + ":room";
        return null;
    }

    private boolean readyForReview() {
        return active && !saved && !rejectedLocation && hasDraftContent() && missing().isEmpty();
    }

    private String beginReview() {
        awaitingConfirmation = readyForReview();
        return awaitingConfirmation ? confirmationSpeech() : null;
    }

    public synchronized void interruptConfirmation() { awaitingConfirmation = false; }

    /** A model's closing suggestion is not evidence that the caller confirmed the fields. */
    public synchronized String nextConfirmationQuestion() {
        if (!active || saved || confirmedForEnd()) return null;
        String review = beginReview();
        if (review != null) return review;
        var required = missing();
        if (required.isEmpty() && rejectedLocation) return "请问具体地点在哪里？";
        if (required.isEmpty()) return "请您说明一下需要登记的具体情况。";
        String code = required.get(0);
        if (code.equals(callbackField)) return "请您报一个方便回拨的号码。";
        return "还需要补充" + template.fieldMap().get(code).name() + "，方便说一下吗？";
    }

    public synchronized void cancel() {
        if (!saved) {
            confirmed = null;
            values.clear();
            withdrawn.clear();
            shortReprompts.clear();
            questions.clear();
            rejectedLocation = false;
            previousQuestion = null;
            previousField = null;
            landmarkHint = null;
            title = null;
            summary = null;
            ticketKind = null;
            active = false;
            defaultCallbackApplied = false;
            callbackQuestions = 0;
            awaitingConfirmation = false;
        }
    }

    public String callbackField() { return callbackField; }
    public synchronized boolean canDefaultCallback() { return defaultCallback != null && !callbackDefaultRejected; }
    public synchronized boolean hasCallback() { return callbackField != null && values.containsKey(callbackField); }
    public synchronized boolean hasLandmarkClue() { return landmarkHint != null; }

    public static boolean asksLocation(String reply) {
        if (reply == null || reply.contains("这些信息正确吗")) return false;
        for (var sentence : reply.split("[。！？!?；;\\n]")) {
            if (sentence.matches(".*(?:小区|地标|标志|地名|路口|位置|地址|门牌|楼栋|哪个区|哪个片区|叫什么名字).*")
                && sentence.matches(".*(?:请问|方便|哪个|哪里|叫什么|具体|能否|还有).*")) return true;
        }
        return false;
    }

    public synchronized void captureLandmark(String speech, String previousReply) {
        if (!active || saved || speech == null || speech.length() > 150 || !asksLocation(previousReply)
            || speech.matches(".*(?:不要登记|取消|转人工|不是|说错|记错|不在|吗|么|[?？]).*")) return;
        var phrases = speech.split("[，,。！!；;\\n]");
        for (int i = phrases.length - 1; i >= 0; i--) {
            String phrase = phrases[i];
            String candidate = phrase.strip().replaceFirst("^(?:(?:嗯|呃|啊)+\\s*|附近有(?:一家|一个|个)?|就在|是在|名字叫|叫)+", "");
            var match = LANDMARK.matcher(candidate);
            if (!match.matches() || VAGUE_LANDMARK.matcher(candidate).matches()
                || candidate.matches("(?:有)?(?:便民超市|普通超市|十字路口|便利店|公交站)(?:附近|旁边|对面|门口)?")) continue;
            boolean vicinity = speech.contains("附近") || speech.contains("超市") && previousReply.contains("超市");
            if (candidate.equals(match.group(1)) && vicinity) candidate += "附近";
            if (locationField != null && values.containsKey(locationField)
                && !java.util.Objects.equals(values.get(locationField), landmarkHint)) return;
            landmarkHint = candidate;
            if (locationField != null) values.put(locationField, candidate);
            return;
        }
    }

    public synchronized String locationFollowUp() {
        var missing = missing();
        String review = beginReview();
        if (review != null) return review;
        if (missing.isEmpty()) return "我已记下这个地标。方便说一下具体出现了什么问题吗？";
        if (missing.get(0).equals(callbackField)) return "我已记下这个地标。请报一个方便回拨的号码。";
        return "我已记下这个地标。还需要补充" + template.fieldMap().get(missing.get(0)).name() + "，方便说一下吗？";
    }

    public synchronized boolean captureLandmarkForFastReply(String speech, String previousReply) {
        if (landmarkHint != null || !GuidedTurnRouting.isOnlyLandmark(speech)) return false;
        captureLandmark(speech, previousReply);
        return landmarkHint != null;
    }

    public synchronized String shortFillerReprompt(String speech, String previousReply) {
        if (!active || saved || awaitingConfirmation || speech == null || speech.length() > 24
            || !FILLER_ONLY.matcher(speech).matches()
            || SPEECH_SEPARATORS.matcher(speech).replaceAll("").isEmpty()) return null;
        boolean callback = asksCallback(previousReply);
        boolean location = asksLocation(previousReply);
        if (callback == location) return null;
        if (callback && !hasCallback() && missing().contains(callbackField) && shortReprompts.add("callback")) {
            return "请报一个方便联系的号码。";
        }
        if (location && !hasLandmarkClue()
            && missing().stream().map(template.fieldMap()::get).anyMatch(GuidedIntake::isLocationField)
            && shortReprompts.add("location")) {
            return "请说一下具体位置，比如小区、路口或附近地标。";
        }
        return null;
    }

    public synchronized CallbackCapture captureCallback(String speech, String callerNumber, String previousReply) {
        if (!active || saved || callbackField == null || speech == null || speech.length() > 96) return CallbackCapture.NONE;
        String normalized = SPEECH_SEPARATORS.matcher(speech).replaceAll("");
        boolean asked = asksCallback(previousReply);
        var clauses = java.util.Arrays.stream(speech.split("[，,。；;！!\\n]"))
            .map(clause -> SPEECH_SEPARATORS.matcher(clause).replaceAll("")).filter(clause -> !clause.isEmpty()).toList();
        boolean acceptsCaller = !speech.contains("?") && !speech.contains("？")
            && clauses.stream().anyMatch(clause -> USE_CALLER.matcher(clause).matches())
            && clauses.stream().allMatch(clause -> USE_CALLER.matcher(clause).matches() || clause.matches("[嗯啊呃哦]+"));
        if (!acceptsCaller && asked && previousReply.contains("当前来电号码")
            && !speech.contains("?") && !speech.contains("？")
            && (Set.of("可以", "好", "好的", "可以的", "对", "是的", "嗯可以").contains(normalized)
                || normalized.matches("[嗯呃啊哦]*(?:用)?当前来电(?:就行|可以)?"))) {
            acceptsCaller = true;
        }
        if (acceptsCaller) {
            String number = normalizePhone(callerNumber);
            if (number == null) return CallbackCapture.CALLER_UNAVAILABLE;
            callbackDefaultRejected = false;
            setExplicitCallback(number);
            return CallbackCapture.CAPTURED;
        }
        var match = SPOKEN_NUMBER.matcher(speech.strip());
        if (!match.matches() || !asked && !speech.matches(".*(?:电话|手机号|回[拨电]号码).*")) return CallbackCapture.NONE;
        String number = normalizePhone(match.group(1));
        if (number == null) return CallbackCapture.INVALID;
        setExplicitCallback(number);
        return CallbackCapture.CAPTURED;
    }

    public boolean asksCallback(String reply) {
        if (callbackField == null || reply == null || reply.contains("这些信息正确吗")) return false;
        for (String sentence : reply.split("[。！？!?；;\\n]")) {
            if (sentence.matches(".*(?:电话|手机号|回[拨电]的?号码|联系的号码|联系方式|来电号码).*")
                && sentence.matches(".*(?:请问|请报|请您报|直接报|多少|方便|提供|留下|回拨吗|报一下|号码吗|换一个).*")) return true;
        }
        return false;
    }

    public synchronized boolean callbackQuestionLimitReached(String reply) {
        if (!active || saved || hasCallback() || !asksCallback(reply)) return false;
        if (callbackQuestions >= 2) return true;
        callbackQuestions++;
        return false;
    }

    public synchronized String callbackFollowUp() {
        var missing = missing();
        if (!missing.isEmpty()) {
            return "好的，回电号码已记录。还需要补充" + template.fieldMap().get(missing.get(0)).name() + "，方便说一下吗？";
        }
        return nextConfirmationQuestion();
    }

    public enum CallbackCapture { NONE, CAPTURED, INVALID, CALLER_UNAVAILABLE }

    public synchronized void noteCallbackPreference(String speech) {
        if (saved || callbackField == null || speech == null || speech.contains("?") || speech.contains("？")
            || !CHANGE_CALLBACK.matcher(SPEECH_SEPARATORS.matcher(speech).replaceAll("")).find()) return;
        callbackDefaultRejected = true;
        defaultCallbackApplied = false;
        values.remove(callbackField);
        awaitingConfirmation = false;
    }

    private void setExplicitCallback(String number) {
        values.put(callbackField, number);
        defaultCallbackApplied = false;
        callbackQuestions = 0;
    }

    private static String normalizePhone(String text) {
        if (text == null) return null;
        String number = text.strip().replaceAll("[ \\t-]", "");
        return PHONE_NUMBER.matcher(number).matches() ? number : null;
    }

    public synchronized void collect(Map<String, Object> updates, boolean requestConfirmation) {
        collect(updates, requestConfirmation, null, null);
    }

    public synchronized void collect(Map<String, Object> updates, boolean requestConfirmation, String title, String summary) {
        collect(updates, requestConfirmation, title, summary, null);
    }

    public synchronized void collect(Map<String, Object> updates, boolean requestConfirmation, String title, String summary, String speech) {
        if (saved) return;
        rejectedLocation = false;
        summary = factualDescription(summary);
        noteCallbackPreference(speech);
        var previous = Map.copyOf(values);
        active = true;
        if (updates != null) {
            template.fieldMap().forEach((code, field) -> {
                if (!updates.containsKey(code) || inferredFields.contains(code)) return;
                Object value = updates.get(code);
                if (value instanceof String text) {
                    if (isLocationField(field) && ("INPUT".equals(field.type()) || "TEXTAREA".equals(field.type()))
                        && !supportedLocation(text, speech, previous.get(code))) {
                        rejectedLocation = true;
                        return;
                    }
                    if ("问题描述".equals(field.name()) || "工单内容".equals(field.name())) {
                        value = factualDescription(text);
                    }
                }
                if (landmarkHint != null && isLocationField(field)) {
                    boolean correction = speech != null && speech.matches(".*(?:位置|地址|地标|小区).*")
                        && speech.matches(".*(?:说错|记错|改一下|不对|不是).*");
                    if (value == null && !correction || value instanceof String text && speech != null
                        && (!SPEECH_SEPARATORS.matcher(speech).replaceAll("").contains(SPEECH_SEPARATORS.matcher(text).replaceAll(""))
                            || VAGUE_LANDMARK.matcher(text).matches())) return;
                    if (correction) landmarkHint = null;
                }
                if (code.equals(callbackField)) {
                    String phone = value instanceof String text ? normalizePhone(text) : null;
                    if (phone != null && (speech == null
                        || modelCallbackEvidence(speech, phone, defaultCallback != null || callbackDefaultRejected))) setExplicitCallback(phone);
                    return;
                }
                if (value == null) {
                    values.remove(code);
                    withdrawn.add(code);
                } else if (valid(field, value)) {
                    withdrawn.remove(code);
                    values.put(code, value instanceof Collection<?> items ? List.copyOf(items) : value);
                }
            });
        }
        if (canDefaultCallback() && !hasCallback()) {
            values.put(callbackField, defaultCallback);
            defaultCallbackApplied = true;
        }
        template.fields().stream().filter(field -> field.parentFieldCode() != null)
            .filter(field -> !field.matchesParent(values.get(field.code()), values.get(field.parentFieldCode())))
            .forEach(field -> values.remove(field.code()));
        boolean changed = !values.equals(previous);
        if (changed || nonBlank(title)) this.title = nonBlank(title) ? limit(title.strip().replaceAll("\\s+", " "), 80) : null;
        if (changed || nonBlank(summary)) this.summary = nonBlank(summary) ? limit(summary.strip(), 3600) : null;
        awaitingConfirmation = requestConfirmation && readyForReview();
    }

    private boolean supportedLocation(String text, String speech, Object prior) {
        if (text.length() > 4000 || text.isBlank()) return false;
        String compact = SPEECH_SEPARATORS.matcher(text).replaceAll("");
        if (compact.isEmpty() || compact.length() <= 64 && FAULT_ONLY.matcher(compact).matches()) return false;
        if (FAULT_CLAUSE.matcher(compact).find() && !LOCATION_EVIDENCE.matcher(compact).find()
            && !LANDMARK.matcher(compact).find()) return false;
        if (compact.matches(".*(?:缴费|交水费|交给|代收|支付水费).*")) return false;
        if (speech == null || text.equals(prior)) return true;
        if (GuidedTurnRouting.payeeOnly(speech)) return false;
        String spoken = normalizeLocation(speech);
        String candidate = normalizeLocation(text);
        if (spoken.contains(candidate)) return true;
        for (var field : collectionFields()) {
            if (!isLocationField(field) || !(values.get(field.code()) instanceof String known)) continue;
            String prefix = normalizeLocation(known);
            if (candidate.startsWith(prefix) && spoken.contains(candidate.substring(prefix.length()))) return true;
        }
        return false;
    }

    private static String normalizeLocation(String value) {
        String compact = SPEECH_SEPARATORS.matcher(value).replaceAll("").replace("号楼", "栋").replace('幢', '栋');
        String digits = "零一二三四五六七八九";
        for (int i = 0; i < digits.length(); i++) compact = compact.replace(digits.charAt(i), (char) ('0' + i));
        return compact;
    }

    private static String factualDescription(String value) {
        if (value == null) return null;
        String cleaned = INTERNAL_NOTE.matcher(value).replaceAll("");
        return cleaned.equals(value) ? value : cleaned.replaceFirst("^[，,。；;\\s]+", "");
    }

    private static boolean modelCallbackEvidence(String speech, String phone, boolean requirePhoneContext) {
        String context = requirePhoneContext
            ? "(?:回[拨电访](?:电话|号码)|联系(?:电话|方式|号码)|电话号码|手机号|电话)(?:是|为|改为|换成|改成|用|打)?[：:，,]*"
            : "(?<![0-9+])";
        return Pattern.compile(context + Pattern.quote(phone) + "(?![0-9])")
            .matcher(speech.replaceAll("[ \\t-]", "")).find();
    }

    public synchronized String collectedTitle() { return title; }
    public synchronized String collectedSummary() { return summary; }

    public synchronized String draftTitle() {
        if (nonBlank(title) && !title.equals(template.templateName())) return title;
        return "来电事项待核实";
    }

    public synchronized String draftSummary() {
        String result = nonBlank(summary) ? summary : template.fields().stream().filter(field -> "TEXTAREA".equals(field.type()))
            .map(field -> values.get(field.code())).filter(String.class::isInstance).map(String.class::cast)
            .filter(GuidedIntake::nonBlank).findFirst().map(value -> limit(value, 3600)).orElse("");
        if (landmarkHint == null || result.contains(landmarkHint)) return result;
        return "位置线索（待核实）：" + landmarkHint + (result.isBlank() ? "" : "\n" + result);
    }

    public synchronized void summarizeTicketKind(String suggestion) {
        if (!saved) ticketKind = "formal".equals(suggestion) || "simple".equals(suggestion) ? suggestion : null;
    }

    public synchronized String ticketKind() { return ticketKind; }

    public synchronized boolean hasDraftContent() {
        return values.size() > (defaultCallbackApplied ? 1 : 0) || landmarkHint != null || nonBlank(summary);
    }

    private static boolean nonBlank(String value) { return value != null && !value.isBlank(); }

    private static String limit(String value, int max) {
        return value.codePointCount(0, value.length()) <= max ? value : value.substring(0, value.offsetByCodePoints(0, max));
    }

    public synchronized List<String> missing() {
        return reviewMissing().stream().filter(code -> !inferredFields.contains(code))
            .filter(code -> landmarkHint == null || !isLocationField(template.fieldMap().get(code))).toList();
    }

    private static boolean isLocationField(AiTicketTemplateContext.Field field) {
        String name = field.name().strip();
        return LOCATION_NAMES.contains(name) || LOCATION_DETAILS.contains(name);
    }

    public synchronized List<String> reviewMissing() {
        return template.fields().stream().filter(field -> field.required() || callbackDefaultRejected && field.code().equals(callbackField))
            .filter(field -> !values.containsKey(field.code())).map(AiTicketTemplateContext.Field::code).toList();
    }

    public synchronized String confirmationSpeech() {
        if (!awaitingConfirmation) return null;
        var facts = new java.util.ArrayList<>(template.fields().stream()
            .filter(field -> values.containsKey(field.code()))
            .filter(field -> !Set.of("SELECT", "RADIO", "CHECKBOX", "MULTI_SELECT").contains(field.type()))
            .map(field -> landmarkHint != null && field.code().equals(locationField) && landmarkHint.equals(values.get(field.code()))
                ? "位置线索：" + landmarkHint
                : field.code().equals(callbackField) ? field.name() + "尾号：" + lastFour(values.get(field.code()))
                : field.name() + "：" + values.get(field.code()))
            .toList());
        if (landmarkHint != null && (locationField == null || !landmarkHint.equals(values.get(locationField)))) facts.add("位置线索：" + landmarkHint);
        return facts.isEmpty() ? "请确认是否按您刚才描述的情况登记？"
            : "请核对一下：" + String.join("；", facts).replaceFirst("[。；]+$", "") + "。这些信息正确吗？";
    }

    private static String lastFour(Object value) {
        String number = value.toString();
        return number.substring(Math.max(0, number.length() - 4));
    }

    private static boolean valid(AiTicketTemplateContext.Field field, Object value) {
        return switch (field.type()) {
            case "FILE" -> false;
            case "SELECT", "RADIO" -> value instanceof String text && field.options().contains(text);
            case "CHECKBOX", "MULTI_SELECT" -> value instanceof Collection<?> items && !items.isEmpty()
                && items.stream().allMatch(item -> item instanceof String text && field.options().contains(text));
            case "NUMBER" -> value instanceof Number;
            default -> value instanceof String text && !text.isBlank() && text.length() <= 4000;
        };
    }
}
