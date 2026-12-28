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
    private static final Set<String> CALLBACK_CODES = Set.of("contactphone", "contactnumber", "contacttel", "contactmobile",
        "callbackphone", "callbacktel", "callbacknumber", "mobile", "phone");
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
    private String landmarkHint;
    private String partialPlace;
    private String collectingField;
    private final LinkedHashMap<String, Object> values = new LinkedHashMap<>();
    private boolean active;
    private boolean awaitingConfirmation;
    private boolean saved;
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
        this.callbackField = resolveCallbackField(template, this.inferredFields);
        this.defaultCallback = callbackField == null ? null : normalizePhone(inboundCallerNumber);
        this.locationField = resolveLocationField(template, this.inferredFields);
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
        return awaitingConfirmation && !saved && previousReply != null && previousReply.equals(confirmationSpeech())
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
        if (!active || saved || awaitingConfirmation || reply == null || reply.isBlank()) return reply;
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
        String key = field.isEmpty() ? "@" + normalized : field;
        boolean blocked = values.containsKey(field) || inferredFields.contains(field)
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
        if (!missing().isEmpty() || !hasDraftContent()) return null;
        awaitingConfirmation = true;
        return confirmationSpeech();
    }

    public synchronized void interruptConfirmation() { awaitingConfirmation = false; }
    public synchronized void cancel() {
        if (!saved) {
            values.clear();
            shortReprompts.clear();
            questions.clear();
            previousQuestion = null;
            previousField = null;
            landmarkHint = null;
            partialPlace = null;
            collectingField = null;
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
        if (reply == null || reply.contains("这些信息正确吗") || reply.contains("请核对")) return false;
        for (var sentence : reply.split("[。！？!?；;\\n]")) {
            if (asksIssueSentence(sentence)) continue;
            if (sentence.matches(".*(?:位置|地址|小区|哪里|哪儿|哪个区|哪个片区|地标|标志|地名|路口|门牌|楼栋|超市|叫什么名字).*")
                && sentence.matches(".*(?:请问|方便|哪个|哪里|哪儿|叫什么|具体|能否|还有).*")) return true;
        }
        return false;
    }

    public static boolean asksIssue(String reply) {
        if (reply == null || reply.contains("这些信息正确吗") || reply.contains("请核对")) return false;
        for (var sentence : reply.split("[。！？!?；;\\n]")) {
            if (asksIssueSentence(sentence)) return true;
        }
        return false;
    }

    private static boolean asksIssueSentence(String sentence) {
        if (sentence == null || sentence.isBlank()) return false;
        if (sentence.matches(".*(?:地址|位置|小区|门牌|楼栋|单元).*")) return false;
        return sentence.matches(".*(?:请问|具体|什么|哪里|哪儿).*")
            && sentence.matches(".*(?:问题|故障|情况|怎么了|漏水|描述|报修内容).*");
    }

    public synchronized boolean asksCollectedField(String reply) {
        return collectingField != null || currentSlot() != null
            || !askedMissingFields(reply).isEmpty() || asksLocation(reply) || asksIssue(reply) || asksCallback(reply);
    }

    public synchronized String captureCurrentAnswer(String speech, String previousReply) {
        if (!active || saved || awaitingConfirmation || speech == null || speech.length() > 120) return null;
        if (asksCallback(previousReply)) return null;
        String field = currentCollectField(previousReply);
        if (field == null) return null;
        if (field.equals(issueField())) return captureIssueAnswer(speech, previousReply == null ? "请问具体是什么问题？" : previousReply);
        if (isLocationField(template.fieldMap().get(field))) {
            String asked = previousReply != null && (asksLocation(previousReply) || previousReply.contains(
                template.fieldMap().get(field).name())) ? previousReply : askField(field);
            return captureSpokenLocation(speech, asked);
        }
        String asked = previousReply != null && template.fieldMap().get(field).name() != null
            && previousReply.contains(template.fieldMap().get(field).name()) ? previousReply : askField(field);
        return captureAskedAnswer(speech, asked);
    }

    private String currentCollectField(String previousReply) {
        String asked = askedMissingField(previousReply);
        if (asked != null) return asked;
        if (locationField != null && !values.containsKey(locationField) && asksLocation(previousReply)) return locationField;
        if (collectingField != null && !values.containsKey(collectingField)) return collectingField;
        return currentSlot();
    }

    private String currentSlot() {
        if (!active || saved || awaitingConfirmation) return null;
        String issue = issueField();
        if (issue != null && !values.containsKey(issue)) return issue;
        if (locationField != null && !values.containsKey(locationField) && landmarkHint == null) return locationField;
        var missing = missing();
        return missing.isEmpty() ? null : missing.get(0);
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
        if (missing.isEmpty() && hasDraftContent()) {
            awaitingConfirmation = true;
            return confirmationSpeech();
        }
        if (missing.isEmpty()) return "请问具体是什么问题？";
        return askField(missing.get(0));
    }

    public synchronized String askField(String code) {
        var field = code == null ? null : template.fieldMap().get(code);
        return field == null || field.name() == null || field.name().isBlank() ? "请问还需要补充什么？" : "请问" + field.name().strip() + "？";
    }

    public synchronized String captureIssueAnswer(String speech, String previousReply) {
        if (!active || saved || awaitingConfirmation || speech == null || previousReply == null || speech.length() > 120) return null;
        if (speech.matches("(?s).*(?:投诉|举报|人工|转接|取消|吗|么|[?？]|说错|记错|改成|更正|不是|不对).*")) return null;
        if (speech.strip().matches("(?:(?:嗯|啊|哦|好(?:的)?|对(?:的)?|是(?:的)?)[，,。！!\\s]*)+")) return null;
        String issue = issueField();
        if (issue == null || values.containsKey(issue)) return null;
        String issueName = template.fieldMap().get(issue).name();
        boolean askedIssue = asksIssue(previousReply) || issue.equals(askedMissingField(previousReply))
            || issue.equals(collectingField) || issue.equals(currentSlot())
            || issueName != null && previousReply.contains(issueName.strip());
        if (!askedIssue) return null;
        if (asksLocation(previousReply) && !asksIssue(previousReply) && !issue.equals(collectingField)) return null;
        String value = speech.strip().replaceFirst("^(?:(?:嗯|呃|啊)[，,、\\s]*)+", "").replaceFirst("[。！!\\s]+$", "");
        if (value.isBlank() || value.length() < 2) return null;
        values.put(issue, value);
        if (canDefaultCallback() && !hasCallback()) {
            values.put(callbackField, defaultCallback);
            defaultCallbackApplied = true;
        }
        return nextCollectPrompt();
    }

    public synchronized String captureSpokenLocation(String speech, String previousReply) {
        if (!active || saved || awaitingConfirmation || speech == null || previousReply == null || speech.length() > 64
            || speech.matches("(?s).*(?:投诉|举报|人工|转接|取消|吗|么|[?？]|说错|记错|改成|更正|不是|不对).*")) return null;
        if (asksIssue(previousReply) && !asksLocation(previousReply)) return null;
        if (askedMissingFields(previousReply).isEmpty() && !asksLocation(previousReply)) return null;
        String spoken = speech.strip()
            .replaceFirst("^(?:(?:嗯|呃|啊)[，,、\\s]*)+", "")
            .replaceFirst("[。！!\\s]+$", "");
        if (spoken.isBlank()) return null;
        var asked = askedMissingFields(previousReply);
        if (asked.isEmpty() && locationField != null && !values.containsKey(locationField)
            && (asksLocation(previousReply) || missing().contains(locationField))) {
            asked = List.of(locationField);
        }
        if (asked.size() != 1) return null;
        String code = asked.get(0);
        var field = template.fieldMap().get(code);
        if (!isLocationField(field) || !usableSpokenPlace(spoken, field)) return null;
        if (values.containsKey(code) && landmarkHint == null) return null;
        if (needsDispatchableAddress(field) && !dispatchableAddress(spoken)) {
            if (partialPlace != null) return null;
            partialPlace = spoken;
            return "请问具体的小区名称和门牌号是哪里？";
        }
        String stored = partialPlace == null || spoken.contains(partialPlace) ? spoken : spoken + "，" + partialPlace;
        values.put(code, stored);
        if (canDefaultCallback() && !hasCallback()) {
            values.put(callbackField, defaultCallback);
            defaultCallbackApplied = true;
        }
        return spokenLocationFollowUp();
    }

    private String spokenLocationFollowUp() {
        return nextCollectPrompt();
    }

    private String nextCollectPrompt() {
        String issue = issueField();
        if (issue != null && !values.containsKey(issue)) {
            collectingField = issue;
            return "请问具体是什么问题？";
        }
        if (locationField != null && !values.containsKey(locationField) && landmarkHint == null) {
            collectingField = locationField;
            return partialPlace == null ? askField(locationField) : "请问具体的小区名称和门牌号是哪里？";
        }
        var missing = missing();
        if (missing.isEmpty() && hasDraftContent()) {
            collectingField = null;
            awaitingConfirmation = true;
            return confirmationSpeech();
        }
        if (missing.isEmpty()) {
            collectingField = issue;
            return "请问具体是什么问题？";
        }
        collectingField = missing.get(0);
        return askField(missing.get(0));
    }

    public synchronized String captureAskedAnswer(String speech, String previousReply) {
        if (!active || saved || awaitingConfirmation || speech == null || previousReply == null || speech.length() > 48) return null;
        if (speech.matches("(?s).*(?:投诉|举报|人工|转接|取消|吗|么|[?？]|说错|记错|改成|更正|不是|不对).*")) return null;
        if (speech.strip().matches("(?:(?:嗯|啊|哦|好(?:的)?|对(?:的)?|是(?:的)?)[，,。！!\\s]*)+")) return null;
        String asked = askedMissingField(previousReply);
        if (asked == null || asked.equals(callbackField) || asked.equals(locationField)) return null;
        var field = template.fieldMap().get(asked);
        String value = speech.strip().replaceFirst("^(?:(?:嗯|呃|啊)[，,、\\s]*)+", "").replaceFirst("[。！!\\s]+$", "");
        if (value.isBlank() || !valid(field, value)) return null;
        values.put(asked, value);
        if (canDefaultCallback() && !hasCallback()) {
            values.put(callbackField, defaultCallback);
            defaultCallbackApplied = true;
        }
        return nextCollectPrompt();
    }

    private String askedMissingField(String previousReply) {
        var named = askedMissingFields(previousReply);
        return named.size() == 1 ? named.get(0) : null;
    }

    private List<String> askedMissingFields(String previousReply) {
        if (previousReply == null) return List.of();
        return missing().stream()
            .filter(code -> {
                String name = template.fieldMap().get(code).name();
                return name != null && !name.isBlank() && previousReply.contains(name.strip());
            })
            .toList();
    }

    private static String resolveCallbackField(AiTicketTemplateContext template, Set<String> inferredFields) {
        if (configured(template.phoneField(), template, inferredFields)) return template.phoneField();
        var fields = template.fields().stream().filter(field -> "INPUT".equals(field.type()))
            .filter(field -> !inferredFields.contains(field.code()))
            .filter(field -> containsRole(field.name(), "电话", "手机")
                || CALLBACK_CODES.contains(field.code().replace("_", "").toLowerCase(java.util.Locale.ROOT)))
            .toList();
        return fields.size() == 1 ? fields.get(0).code() : null;
    }

    private static String resolveLocationField(AiTicketTemplateContext template, Set<String> inferredFields) {
        if (configured(template.regionField(), template, inferredFields)) {
            var region = template.fieldMap().get(template.regionField());
            if (region != null && Set.of("INPUT", "TEXTAREA").contains(region.type())) return template.regionField();
        }
        var fields = template.fields().stream().filter(field -> Set.of("INPUT", "TEXTAREA").contains(field.type()))
            .filter(field -> !inferredFields.contains(field.code()))
            .filter(field -> containsRole(field.name(), "地址", "位置"))
            .toList();
        return fields.size() == 1 ? fields.get(0).code() : null;
    }

    private static boolean configured(String code, AiTicketTemplateContext template, Set<String> inferredFields) {
        return code != null && !code.isBlank() && template.fieldMap().containsKey(code) && !inferredFields.contains(code);
    }

    private static boolean containsRole(String name, String... markers) {
        if (name == null) return false;
        for (String marker : markers) if (name.contains(marker)) return true;
        return false;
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
            && missing().stream().map(template.fieldMap()::get).anyMatch(this::isLocationField)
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
        if (callbackField == null || reply == null || reply.contains("这些信息正确吗") || reply.contains("请核对")) return false;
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
        if (!missing.isEmpty()) return askField(missing.get(0));
        awaitingConfirmation = true;
        return confirmationSpeech();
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

    public synchronized String startConfiguredRequest(String speech) {
        if (active || saved || speech == null) return null;
        String text = speech.strip();
        if (text.length() < 2 || text.length() > 80) return null;
        String compact = SPEECH_SEPARATORS.matcher(text).replaceAll("");
        String category = uniqueCategoryCue(compact);
        if (category != null) {
            if (text.matches("(?s).*(?:举报|人工|转接|取消|受伤|不舒服|中毒|触电|怎么办|怎么|如何|[?？]).*")) return null;
        } else {
            var path = GuidedTurnRouting.select(text, false);
            if (path != GuidedTurnRouting.Path.KNOWLEDGE_RETRIEVAL) return null;
            if (text.matches("(?s).*(?:投诉|举报|人工|转接|取消|受伤|不舒服|中毒|触电|怎么办|怎么|如何|吗|么|[?？]).*")) return null;
        }
        String cue = category != null ? category : uniqueConfiguredCue(text);
        if (cue == null) return null;
        var updates = new LinkedHashMap<String, Object>();
        String issue = issueField();
        if (issue != null && !cueOnlySpeech(text, cue)) updates.put(issue, text);
        collect(updates, false, null, null, text);
        summarizeTicketKind("formal");
        return nextCollectPrompt();
    }

    private String uniqueConfiguredCue(String speech) {
        String text = SPEECH_SEPARATORS.matcher(speech).replaceAll("");
        String category = uniqueCategoryCue(text);
        if (category != null) return category;
        var matched = new java.util.ArrayList<String>();
        addCue(matched, template.templateName());
        for (var field : template.fields()) {
            if (!Set.of("SELECT", "RADIO", "CHECKBOX", "MULTI_SELECT").contains(field.type())) continue;
            if (field.options() != null) field.options().forEach(option -> addCue(matched, option));
            if (field.optionLabels() != null) field.optionLabels().values().forEach(label -> addCue(matched, label));
        }
        String selected = null;
        for (String cue : matched) {
            String normalized = SPEECH_SEPARATORS.matcher(cue).replaceAll("");
            if (normalized.length() < 2 || CUE_STOP.contains(normalized) || !text.contains(normalized)) continue;
            if (selected == null || normalized.length() > selected.length()) selected = normalized;
            else if (!normalized.equals(selected) && normalized.length() == selected.length()) return null;
        }
        return selected;
    }

    private String uniqueCategoryCue(String text) {
        var category = template.fields().stream()
            .filter(field -> Set.of("SELECT", "RADIO").contains(field.type()) && field.parentFieldCode() == null)
            .filter(field -> inferredFields.contains(field.code()) || "工单类别".equals(field.name()) || "工单类型".equals(field.name()))
            .toList();
        if (category.size() != 1 || category.get(0).optionLabels() == null) return null;
        var labels = category.get(0).optionLabels().values().stream()
            .map(label -> SPEECH_SEPARATORS.matcher(label).replaceAll(""))
            .filter(label -> label.length() >= 2 && !CUE_STOP.contains(label))
            .distinct().toList();
        String selected = null;
        for (String label : labels) {
            if (!categoryCueHit(text, label, labels)) continue;
            if (selected != null && !selected.equals(label)) return null;
            selected = label;
        }
        return selected;
    }

    private static boolean categoryCueHit(String text, String label, List<String> labels) {
        String core = categorySpeechCore(text);
        if (text.contains(label) || core.contains(label) || core.equals(label)) return true;
        if (label.length() < 4) return false;
        String suffix = label.substring(label.length() - 2);
        if (CUE_STOP.contains(suffix) || suffix.length() < 2) return false;
        long owners = labels.stream().filter(item -> item.endsWith(suffix)).count();
        return owners == 1 && core.equals(suffix);
    }

    private static String categorySpeechCore(String text) {
        if (text == null) return "";
        return text.replaceFirst("^(?:我要|我想|帮我|给我|那个|就是)+", "")
            .replaceFirst("(?:一下|登记|处理)+$", "")
            .replaceFirst("[吗么啊呀呢吧]+$", "");
    }

    private boolean cueOnlySpeech(String speech, String cue) {
        String text = SPEECH_SEPARATORS.matcher(speech).replaceAll("");
        String normalizedCue = SPEECH_SEPARATORS.matcher(cue).replaceAll("");
        String rest = text.replace(normalizedCue, "");
        if (normalizedCue.length() >= 4) rest = rest.replace(normalizedCue.substring(normalizedCue.length() - 2), "");
        rest = rest.replaceFirst("^(?:我要|我想|帮我|给我|那个|就是)+", "")
            .replaceFirst("(?:一下|登记|处理)?$", "")
            .replaceAll("[吗么啊呀呢吧]", "");
        return rest.length() <= 1;
    }

    private static void addCue(List<String> cues, String cue) {
        if (cue != null && !cue.isBlank() && !cues.contains(cue.strip())) cues.add(cue.strip());
    }

    private String issueField() {
        var named = collectionFields().stream()
            .filter(field -> "TEXTAREA".equals(field.type()))
            .filter(field -> containsRole(field.name(), "问题描述", "工单内容", "诉求", "咨询内容", "反映内容"))
            .map(AiTicketTemplateContext.Field::code).toList();
        if (named.size() == 1) return named.get(0);
        var areas = collectionFields().stream().filter(field -> "TEXTAREA".equals(field.type()))
            .map(AiTicketTemplateContext.Field::code).toList();
        return areas.size() == 1 ? areas.get(0) : null;
    }

    private static final Set<String> CUE_STOP = Set.of("其他", "其它", "咨询", "查询", "问题", "类型", "工单", "办理");

    public synchronized void collect(Map<String, Object> updates, boolean requestConfirmation) {
        collect(updates, requestConfirmation, null, null);
    }

    public synchronized void collect(Map<String, Object> updates, boolean requestConfirmation, String title, String summary) {
        collect(updates, requestConfirmation, title, summary, null);
    }

    public synchronized void collect(Map<String, Object> updates, boolean requestConfirmation, String title, String summary, String speech) {
        if (saved) return;
        noteCallbackPreference(speech);
        var previous = Map.copyOf(values);
        active = true;
        if (updates != null) {
            template.fieldMap().forEach((code, field) -> {
                if (!updates.containsKey(code) || inferredFields.contains(code)) return;
                Object value = updates.get(code);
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
                if (value == null) values.remove(code);
                else if (valid(field, value)) values.put(code, value instanceof Collection<?> items ? List.copyOf(items) : value);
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
        awaitingConfirmation = requestConfirmation && hasDraftContent() && missing().isEmpty();
    }

    private static boolean modelCallbackEvidence(String speech, String phone, boolean requirePhoneContext) {
        String context = requirePhoneContext
            ? "(?:回[拨电访](?:电话|号码)|联系(?:电话|方式|号码)|电话号码|手机号|电话)(?:是|为|改为|换成|改成|用|打)?[：:，,]*"
            : "(?<![0-9+])";
        return Pattern.compile(context + Pattern.quote(phone) + "(?![0-9])")
            .matcher(speech.replaceAll("[ \\t-]", "")).find();
    }

    public synchronized String draftTitle() {
        if (nonBlank(title) && !title.equals(template.templateName())) return title;
        return "来电事项待核实";
    }

    public synchronized String draftSummary() {
        String result = nonBlank(summary) ? summary : template.fields().stream().filter(field -> "TEXTAREA".equals(field.type()))
            .map(field -> values.get(field.code())).filter(String.class::isInstance).map(String.class::cast)
            .filter(GuidedIntake::nonBlank).findFirst().map(value -> limit(value, 3600)).orElse("");
        if (partialPlace != null && !result.contains(partialPlace)) {
            result = partialPlace + (result.isBlank() ? "" : "\n" + result);
        }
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

    private boolean isLocationField(AiTicketTemplateContext.Field field) {
        if (field == null) return false;
        if (field.code().equals(locationField)) return true;
        return containsRole(field.name(), "地址", "位置", "小区", "地标");
    }

    private static boolean usableSpokenPlace(String spoken, AiTicketTemplateContext.Field field) {
        if (spoken == null || spoken.isBlank() || spoken.matches("(?:嗯|啊|哦|好的?|对的?|是的?|不知道|不清楚)")) return false;
        if (spoken.matches(".*[0-9].*")) return true;
        boolean namedCommunity = field != null && field.name() != null && field.name().contains("小区")
            && !field.name().contains("地址") && !field.name().contains("位置");
        return spoken.length() >= (namedCommunity ? 6 : 2);
    }

    private static boolean needsDispatchableAddress(AiTicketTemplateContext.Field field) {
        return field != null && field.name() != null && field.name().contains("地址");
    }

    static boolean dispatchableAddress(String spoken) {
        if (spoken == null || spoken.isBlank()) return false;
        boolean area = spoken.matches(".*(?:小区|花园|社区|苑|村|路|街|巷|道).*");
        boolean door = spoken.matches(".*(?:[0-9０-９]+|[一二三四五六七八九十]+).*(?:号楼|号院|栋|单元|号|室|楼).*")
            || spoken.matches(".*(?:号楼|栋|单元).*(?:[0-9０-９]+|[一二三四五六七八九十]+).*");
        return area && door || spoken.matches(".*(?:[0-9０-９]+|[一二三四五六七八九十]+)(?:号楼|栋|单元).*");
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
                : field.code().equals(callbackField) ? "电话尾号：" + lastFour(values.get(field.code()))
                : field.name() + values.get(field.code()))
            .toList());
        if (landmarkHint != null && (locationField == null || !landmarkHint.equals(values.get(locationField)))) facts.add("位置线索：" + landmarkHint);
        return facts.isEmpty() ? "请确认是否按刚才的信息登记？"
            : "请核对：" + String.join("，", facts) + "。对吗？";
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
