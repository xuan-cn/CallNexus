package org.dromara.ai.service.model;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

@Tag("dev")
class GuidedUnifiedIntakeTest {
    @ParameterizedTest
    @ValueSource(strings = {"报修。", "我要报修", "帮我报修一下"})
    void categoryCueStartsIntakeWithoutStoringTheCueAsTheIssue(String speech) {
        var intake = liveIntake();
        assertEquals("请问具体是什么问题？", intake.startConfiguredRequest(speech));
        assertTrue(intake.active());
        assertFalse(intake.values().containsKey("reason"));
    }

    @Test
    void topicMentionStillStartsFromTheConfiguredTopicLabel() {
        var intake = liveIntake();
        assertEquals("请问联系地址？", intake.startConfiguredRequest("家里漏水了。"));
        assertEquals("家里漏水了。", intake.values().get("reason"));
    }

    @Test
    void otherRepairTopicIsNotTreatedAsTheCategorySuffix() {
        var intake = liveIntake();
        assertEquals("请问具体是什么问题？", intake.startConfiguredRequest("其他报修"));
        assertFalse(intake.values().containsKey("reason"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"厨房漏水。", "卫生间管子破了", "屋里一直滴水"})
    void issueAnswersAreStoredByTheCurrentSlotNotByAFixedPhrase(String speech) {
        var intake = startedCueOnly();
        assertEquals("请问联系地址？", intake.captureCurrentAnswer(speech, "请问具体是什么问题？"));
        assertEquals(speech.replaceAll("[。！!]$", ""), intake.values().get("reason"));
        assertFalse(intake.values().containsKey("address"));
    }

    @Test
    void modelIssueQuestionDoesNotTreatTheProblemAsAnAddress() {
        var intake = startedCueOnly();
        String asked = "请问具体是哪里漏水或出现什么故障？";
        assertFalse(GuidedIntake.asksLocation(asked));
        assertTrue(GuidedIntake.asksIssue(asked));
        assertEquals("请问联系地址？", intake.captureCurrentAnswer("厨房漏水。", asked));
        assertEquals("厨房漏水", intake.values().get("reason"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"洗菜的地方。", "灶台那里", "卫生间门口"})
    void incompletePlaceAnswersAskForCommunityAndDoorNumber(String speech) {
        var intake = startedWithIssue("屋里一直滴水");
        assertEquals("请问具体的小区名称和门牌号是哪里？",
            intake.captureCurrentAnswer(speech, "请问漏水的具体地址是哪里？"));
        assertFalse(intake.values().containsKey("address"));
        assertEquals("屋里一直滴水", intake.values().get("reason"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"西怡小区2号楼2单元502。", "建设路18号3单元201", "幸福花园5栋1单元101"})
    void completeAddressIsStoredAndKeepsTheEarlierIssue(String speech) {
        var intake = startedWithIssue("屋里一直滴水");
        String reply = intake.captureCurrentAnswer(speech, "请问联系地址？");
        assertTrue(reply.contains("请核对"));
        assertTrue(reply.contains("屋里一直滴水"));
        assertEquals(speech.replaceAll("[。！!]$", ""), intake.values().get("address"));
        assertEquals("屋里一直滴水", intake.values().get("reason"));
        assertTrue(intake.confirms("对的。"));
    }

    @Test
    void vaguePlaceThenCompleteAddressKeepsIssueAndConfirms() {
        var intake = startedWithIssue("厨房漏水");
        assertEquals("请问具体的小区名称和门牌号是哪里？",
            intake.captureCurrentAnswer("嗯，洗菜的地方。", "请问漏水的具体地址是哪里？"));
        String reply = intake.captureCurrentAnswer("西怡小区2号楼2单元502。", "请问具体的小区名称和门牌号是哪里？");
        assertTrue(reply.contains("请核对"));
        assertEquals("厨房漏水", intake.values().get("reason"));
        assertTrue(String.valueOf(intake.values().get("address")).contains("西怡小区2号楼2单元502"));
        assertFalse(String.valueOf(intake.values().get("reason")).contains("西怡小区"));
    }

    @Test
    void selectRegionIsNotUsedAsTheSpokenAddressField() {
        var intake = startedWithIssue("屋里一直滴水");
        intake.captureCurrentAnswer("西怡小区2号楼2单元502。", "请问联系地址？");
        assertFalse(intake.values().containsKey("region"));
        assertEquals("西怡小区2号楼2单元502", intake.values().get("address"));
    }

    @Test
    void knowledgeQuestionDoesNotStartConfiguredIntake() {
        var intake = liveIntake();
        assertNull(intake.startConfiguredRequest("报修怎么办理？"));
        assertFalse(intake.active());
    }

    @ParameterizedTest
    @ValueSource(strings = {"业务投诉吗。", "业业务投诉吗。", "我要投诉"})
    void complaintCategoryCueStartsIntakeWithoutCallingTheModel(String speech) {
        var intake = complaintIntake();
        assertEquals("请问具体是什么问题？", intake.startConfiguredRequest(speech));
        assertTrue(intake.active());
        assertFalse(intake.values().containsKey("reason"));
        assertEquals("请问联系地址？", intake.captureCurrentAnswer("工作人员态度不好。", "请问具体是什么问题？"));
        assertEquals("工作人员态度不好", intake.values().get("reason"));
        assertFalse(intake.values().containsKey("address"));
    }

    @Test
    void complaintHowToQuestionStaysWithTheModel() {
        var intake = complaintIntake();
        assertNull(intake.startConfiguredRequest("投诉怎么办理？"));
        assertFalse(intake.active());
    }

    private static GuidedIntake startedCueOnly() {
        var intake = liveIntake();
        assertEquals("请问具体是什么问题？", intake.startConfiguredRequest("报修。"));
        return intake;
    }

    private static GuidedIntake startedWithIssue(String issue) {
        var intake = startedCueOnly();
        assertEquals("请问联系地址？", intake.captureCurrentAnswer(issue, "请问具体是什么问题？"));
        return intake;
    }

    private static GuidedIntake complaintIntake() {
        var template = new AiTicketTemplateContext(null, null, "报修工单", List.of(
            new AiTicketTemplateContext.Field("category", "工单类别", "SELECT", true, null, List.of("repair", "complaint"),
                Map.of("repair", "业务报修", "complaint", "业务投诉"), null, Map.of()),
            new AiTicketTemplateContext.Field("topic", "工单主题", "SELECT", true, null, List.of("leak", "other"),
                Map.of("leak", "漏水", "other", "其他报修"), "category", Map.of("leak", List.of("repair"), "other", List.of("repair"))),
            new AiTicketTemplateContext.Field("region", "所属区域", "SELECT", false, null, List.of("east", "west"),
                Map.of("east", "东区", "west", "西区"), null, Map.of()),
            new AiTicketTemplateContext.Field("address", "联系地址", "INPUT", true, null, List.of()),
            new AiTicketTemplateContext.Field("reason", "问题描述", "TEXTAREA", false, null, List.of()),
            new AiTicketTemplateContext.Field("callback", "联系电话", "INPUT", true, null, List.of())),
            "callback", "region");
        return new GuidedIntake(template, Set.of("category", "topic"), "13800138000");
    }

    private static GuidedIntake liveIntake() {
        var template = new AiTicketTemplateContext(null, null, "报修工单", List.of(
            new AiTicketTemplateContext.Field("category", "工单类别", "SELECT", true, null, List.of("repair", "complaint"),
                Map.of("repair", "业务报修", "complaint", "投诉建议"), null, Map.of()),
            new AiTicketTemplateContext.Field("topic", "工单主题", "SELECT", true, null, List.of("leak", "other"),
                Map.of("leak", "漏水", "other", "其他报修"), "category", Map.of("leak", List.of("repair"), "other", List.of("repair"))),
            new AiTicketTemplateContext.Field("region", "所属区域", "SELECT", false, null, List.of("east", "west"),
                Map.of("east", "东区", "west", "西区"), null, Map.of()),
            new AiTicketTemplateContext.Field("address", "联系地址", "INPUT", true, null, List.of()),
            new AiTicketTemplateContext.Field("reason", "问题描述", "TEXTAREA", false, null, List.of()),
            new AiTicketTemplateContext.Field("callback", "联系电话", "INPUT", true, null, List.of())),
            "callback", "region");
        return new GuidedIntake(template, Set.of("category", "topic"), "13800138000");
    }
}
