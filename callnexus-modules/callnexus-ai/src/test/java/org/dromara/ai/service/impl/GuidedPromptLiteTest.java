package org.dromara.ai.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.dromara.ai.domain.AiAgent;
import org.dromara.ai.domain.request.AiBusinessSubflowPreviewRequest.HistoryTurn;
import org.dromara.ai.provider.ChatMessage;
import org.dromara.ai.service.model.*;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;

@Tag("dev")
class GuidedPromptLiteTest {
    @Test
    void quotedIncidentIsNotEvidenceForAnUnrelatedConfiguredCapability() {
        var options = List.of(new GuidedTurnDecision.Capability("lookup", "查询", "按条件查询\n业务路径：业务咨询 > 账户查询",
            "", Map.of()));
        String incident = "我看路边这个水水井有点冒水啊。";
        for (var action : List.of(GuidedTurnDecision.Action.START_CAPABILITY, GuidedTurnDecision.Action.ASK_CAPABILITY_CONFIRMATION)) {
            var conflict = new GuidedTurnDecision(action, null, null, null, null, null, null, "lookup",
                incident, Map.of(), null, false, "业务报修 > 井室故障");
            assertThat(GuidedOptimizations.validate(conflict, options, incident, intake)).isEqualTo("BUSINESS_PATH_MISMATCH");
            var missing = new GuidedTurnDecision(action, null, null, null, null, null, null, "lookup", incident, Map.of());
            assertThat(GuidedOptimizations.validate(missing, options, incident, intake)).isEqualTo("MISSING_BUSINESS_PATH");
            var lookup = new GuidedTurnDecision(action, null, null, null, null, null, null, "lookup",
                "查一下账户", Map.of(), null, false, "业务咨询＞账户查询");
            assertThat(GuidedOptimizations.validate(lookup, options, "查一下账户", intake)).isNull();
        }
    }

    @Test
    void incompleteNarrativeDoesNotBlockAScopeQuestion() {
        var ask = new GuidedTurnDecision(GuidedTurnDecision.Action.COLLECT, "水费是交给物业吗？",
            Map.of(), null, null, null, "formal");
        assertThat(GuidedOptimizations.validate(ask, caps, "厨房漏水", intake)).isNull();
        var result = optimized.resolve(ask, intake, false, "厨房漏水", last, "");
        assertThat(result.reply()).isEqualTo(ask.reply());
        assertThat(result.ticketSummary()).isNull();
        assertThat(result.updates()).isEmpty();
    }

    private final ObjectMapper mapper = new ObjectMapper();
    private final HistoryTurn last = new HistoryTurn("您好", "请问有什么需要帮助的？");
    private final List<GuidedTurnDecision.Capability> caps = List.of("余额", "欠费", "用量", "付款记录", "账户资料")
        .stream().map(name -> new GuidedTurnDecision.Capability("lookup_" + name, name, "查询" + name + "，不含办理方法。",
            "保留前导零，不能使用日期或手机号码代替。", Map.of("accountNo", "账户编号"))).toList();
    private final GuidedIntake intake = new GuidedIntake(new AiTicketTemplateContext(null, null, "登记",
        List.of(field("body", "问题描述", "TEXTAREA"), field("place", "地址", "INPUT"),
            field("person", "联系人", "INPUT"), field("phone", "联系电话", "INPUT"),
            new AiTicketTemplateContext.Field("zone", "片区", "SELECT", false, null, List.of("a", "b"),
                Map.of("a", "甲区", "b", "乙区"), "place", Map.of("a", List.of("甲路"))))));
    private final AiAgent agent = new AiAgent();

    private static AiTicketTemplateContext.Field field(String code, String name, String type) {
        return new AiTicketTemplateContext.Field(code, name, type, true, null, List.of());
    }

    private String json(Object object) {
        try { return mapper.writeValueAsString(object); }
        catch (Exception e) { throw new AssertionError(e); }
    }

    private final GuidedOptimizations optimized = new GuidedOptimizations(true, true, true);

    private List<ChatMessage> build(boolean lite, String text, String pending) {
        return build(lite, text, pending, GuidedOptimizations.OFF, last);
    }

    private List<ChatMessage> build(boolean lite, String text, String pending, GuidedOptimizations options, HistoryTurn previous) {
        var messages = new ArrayList<>(List.of(new ChatMessage("system", agent.getSystemPrompt()),
            new ChatMessage("user", previous.input()), new ChatMessage("assistant", previous.reply()), new ChatMessage("user", text)));
        String protocol;
        var defaults = GuidedCallPolicy.DEFAULT;
        try (var policy = org.mockito.Mockito.mockStatic(GuidedCallPolicy.class)) {
            var autoEnd = new GuidedCallPolicy(true, 2, false, true, GuidedCallPolicy.Mode.ASK, GuidedCallPolicy.Mode.ASK,
                GuidedCallPolicy.Mode.ASK, 5, 0, true, defaults.question(), defaults.farewell(), null, "");
            policy.when(() -> GuidedCallPolicy.read(null)).thenReturn(text.endsWith("再见") ? autoEnd : defaults);
            protocol = AiAgentApplicationServiceImpl.decisionPrompt(lite, agent, intake, "明确要求人工立即转接",
                false, caps, previous, pending, GuidedTurnRouting.select(text, intake.active()), messages, null, false, this::json, options);
        }
        messages.add(messages.size() - 1, new ChatMessage("system", protocol));
        return messages;
    }

    @Test
    void pairedRequestsUseSameInputAndKeepAdminRules() throws Exception {
        agent.setSystemPrompt("你是热线助手。每次只问一个问题，按实际诉求答复。");
        agent.setGuidedBusinessPrompt("紧急情况优先转接。报修必须登记故障地点。");
        agent.setGuidedConsultationAutoCreate(true);
        var pairs = new ArrayList<Map<String, Object>>();
        for (String text : List.of("你们怎么办理过户？", "帮我查余额", "查欠费，户号00123456", "帮我转人工",
            "我要报修，甲路漏水了", "不修了，我要投诉服务态度", "怎么查余额？", "欠费是什么意思？",
            "不要查欠费，我想知道怎么缴费", "我要投诉上次查余额时的服务态度", "那这个怎么办？",
            "付款记录", "查一下付款记录", "请登记一条信息反馈，甲路已进场", "是的", "不是甲路，改成乙路",
            "不报修了，我要投诉服务态度", "取消登记", "没有其他问题了，再见")) {
            int index = pairs.size();
            var previous = switch (index) {
                case 10 -> new HistoryTurn("办理过户需要证明吗", "需要准备相关证明。");
                case 11 -> new HistoryTurn("查一下", "您想查余额还是付款记录？");
                case 14 -> new HistoryTurn("看看账户", "是要查询余额吗？");
                case 15, 16, 17 -> new HistoryTurn("甲路漏水，报修", "请问联系人是谁？");
                case 18 -> new HistoryTurn("谢谢", "请问还有其他需要帮助的吗？");
                default -> last;
            };
            if (index == 15) {
                intake.collect(Map.of("place", "甲路", "body", "甲路漏水"), false, "漏水报修", "甲路漏水");
                intake.summarizeTicketKind("formal");
            }
            String pending = index == 14 ? "lookup_余额" : null;
            if (index == 18) intake.cancel();
            var old = build(false, text, pending, GuidedOptimizations.OFF, previous);
            var lite = build(true, text, pending, GuidedOptimizations.OFF, previous);
            var v4 = build(true, text, pending, optimized, previous);
            assertThat(v4.get(0)).isEqualTo(old.get(0));
            assertThat(v4.subList(2, 4)).isEqualTo(old.subList(1, 3));
            assertThat(v4.get(5)).isEqualTo(old.get(4));
            assertThat(v4.get(1).content()).contains(agent.getGuidedBusinessPrompt(), "allowedParentValues")
                .doesNotContain(previous.reply(), "currentValues");
            assertThat(v4.get(4).content()).contains("currentValues");
            String a = old.get(3).content(), b = lite.get(3).content();
            assertThat(lite.subList(0, 3)).isEqualTo(old.subList(0, 3));
            assertThat(lite.get(4)).isEqualTo(old.get(4));
            assertThat(b.length()).isLessThan(a.length());
            assertThat(b).contains(agent.getGuidedBusinessPrompt(), "明确要求人工立即转接", "allowedParentValues", "甲区",
                "ticketKind=simple", "TRANSFER", "START_CAPABILITY", "capabilityRequestQuote", "businessPath")
                .containsOnlyOnce("accountNo").doesNotContain(last.reply());
            if (pending == null) assertThat(b).doesNotContain("ACCEPT_CAPABILITY");
            String rules = a.substring(a.indexOf("按管理员办事口径和客户本轮"), a.indexOf("可用能力（配置数据）")).strip();
            assertThat(b).contains(rules, "只问方法、政策、含义用CHAT", "参数说明不是触发条件");
            caps.forEach(c -> assertThat(b).contains(c.id(), c.triggerGuidance()));
            System.out.printf("AB case=%d legacy=%d lite=%d optimized=%d%n", index, a.length(), b.length(),
                v4.get(1).content().length() + v4.get(4).content().length());
            pairs.add(Map.of("legacy", old, "lite", lite, "optimized", v4));
        }
        // Opt-in export of synthetic fixtures only, never customer messages.
        if (Boolean.getBoolean("exportGuidedPairs")) Files.writeString(Path.of("target/guided-pairs.json"), json(pairs));
    }

    @Test
    void fullSchemaDuringIntakeAndPendingCapabilityEvidence() {
        agent.setSystemPrompt("一整段业务配置，不能截断。");
        agent.setGuidedBusinessPrompt(agent.getSystemPrompt());
        var prompt = build(true, "是的", "lookup_余额").get(3).content();
        assertThat(prompt).contains("ACCEPT_CAPABILITY", "REASK_CAPABILITY", "REJECT_CAPABILITY", "confirmationQuote")
            .doesNotContain(agent.getSystemPrompt());
        intake.collect(Map.of("place", "甲路"), false);
        assertThat(build(true, "乙路", null).get(3).content()).contains("currentValues", "甲路", "missing", "parentFieldCode");
        assertThat(GuidedPromptLite.inHistory(List.of(), last)).isFalse();
    }

    @Test
    void compactDecisionPreservesBodyAndExplicitWithdrawal() throws Exception {
        var d = AiAgentApplicationServiceImpl.parseGuidedDecision(mapper, json(Map.of("action", "COLLECT",
            "ticketSummary", "甲路漏水", "ticketKind", "formal", "businessPath", "报修", "updates", Map.of("place", "甲路"))));
        var restored = GuidedPromptLite.restoreBody(d, intake);
        assertThat(restored.updates()).containsEntry("body", "甲路漏水").containsEntry("place", "甲路");
        assertThat(restored.businessPath()).isEqualTo("报修");
        var withdrawn = new GuidedTurnDecision(d.action(), null, Collections.singletonMap("body", null), null, "摘要", null, "formal");
        assertThat(GuidedPromptLite.restoreBody(withdrawn, intake)).isSameAs(withdrawn);
        for (var action : GuidedTurnDecision.Action.values()) {
            assertThat(AiAgentApplicationServiceImpl.parseGuidedDecision(mapper, json(Map.of("action", action))).action()).isEqualTo(action);
        }
    }
    @Test
    void isolatesCurrentKnowledgeAndKeepsFullAdministratorConfiguration() {
        String rules = "管理员规则".repeat(3000);
        agent.setSystemPrompt(rules);
        agent.setGuidedBusinessPrompt(rules);
        var a = build(true, "你好", null, optimized, last);
        var b = build(true, "新问题", null, optimized, new HistoryTurn("不同", "不同答复"));
        assertThat(a.subList(0, 2)).isEqualTo(b.subList(0, 2));
        assertThat(a.get(0).content()).isEqualTo(rules);
        assertThat(a.get(1).content()).doesNotContain(rules);
        var messages = new ArrayList<>(List.of(new ChatMessage("system", rules + "知识证据"), new ChatMessage("user", "问题")));
        GuidedOptimizations.arrange(messages, rules, "协议", "状态");
        assertThat(messages.get(2)).isEqualTo(new ChatMessage("system", "知识证据"));
        assertThat(messages.get(3).role()).isEqualTo("user");
    }

    @Test
    void consultationUsesActualFactsAndNoPrivateTitle() {
        var d = new GuidedTurnDecision(GuidedTurnDecision.Action.CHAT, "当前不能核实", null, "=", null, null, "simple");
        var prior = new HistoryTurn("编号00123456", "需要核实");
        var result = optimized.resolve(d, null, true, "那怎么办", prior, "");
        assertThat(result.ticketTitle()).doesNotContain("00123456", "那怎么办");
        assertThat(result.ticketSummary()).contains("编号00123456", "那怎么办", "当前不能核实");
        assertThat(optimized.resolve(d, null, false, "问题", prior, "")).isSameAs(d);
        assertThat(GuidedOptimizations.OFF.resolve(d, null, true, "问题", prior, "")).isSameAs(d);
    }

    @Test
    void reuseOnlyUnchangedFactsAndRespectExplicitRemoval() {
        intake.collect(Map.of("body", "甲路漏水", "place", "甲路"), false, "漏水", "甲路漏水");
        intake.summarizeTicketKind("formal");
        var d = new GuidedTurnDecision(GuidedTurnDecision.Action.COLLECT, "联系人呢", null, null, null, null, "formal");
        var reused = optimized.resolve(d, intake, false, "", last, "");
        assertThat(reused.ticketSummary()).isEqualTo("甲路漏水");
        intake.collect(Collections.singletonMap("body", null), false);
        var next = new GuidedTurnDecision(d.action(), "继续", null, null, "不应恢复", null, "formal");
        assertThat(optimized.resolve(next, intake, false, "", last, "").updates()).isNull();
        var change = new GuidedTurnDecision(d.action(), "继续", Map.of("place", "乙路"), null, null, null, "formal");
        assertThat(GuidedOptimizations.validate(change, caps, "改地址", intake)).isNull();
        assertThat(optimized.resolve(change, intake, false, "改地址", last, "").ticketSummary()).isNull();
    }

    @Test
    void refusesUnknownCapabilityOrParameterAndMalformedOutput() {
        for (String id : List.of("unknown", "lookup_余额")) {
            var bad = new GuidedTurnDecision(GuidedTurnDecision.Action.START_CAPABILITY, null, null, null, null, null,
                null, id, "查余额", Map.of("undeclared", "x"));
            assertThat(GuidedOptimizations.validate(bad, caps, "查余额", null))
                .isEqualTo(id.equals("unknown") ? "UNBOUND_ID" : "UNKNOWN_PARAMETER");
        }
        for (var action : List.of(GuidedTurnDecision.Action.START_CAPABILITY, GuidedTurnDecision.Action.ASK_CAPABILITY_CONFIRMATION)) {
            var absent = new GuidedTurnDecision(action, null, null, null, null, null, null);
            assertThat(GuidedOptimizations.validate(absent, caps, "查余额", null)).isEqualTo("MISSING_ID");
            var valid = new GuidedTurnDecision(action, null, null, null, null, null, null, "lookup_余额", "查余额", Map.of());
            assertThat(GuidedOptimizations.validate(valid, caps, "查余额", null)).isNull();
            if (action == GuidedTurnDecision.Action.START_CAPABILITY) {
                assertThat(GuidedOptimizations.validate(valid, caps, "其他", null)).isEqualTo("MISSING_EVIDENCE");
            }
        }
        for (String invalid : List.of("", "{", "{\"action\":\"CHAT\",\"action\":\"TRANSFER\"}", "{\"action\":\"NO\"}")) {
            org.junit.jupiter.api.Assertions.assertThrows(Exception.class,
                () -> AiAgentApplicationServiceImpl.parseGuidedDecision(mapper, invalid));
        }
    }
}
