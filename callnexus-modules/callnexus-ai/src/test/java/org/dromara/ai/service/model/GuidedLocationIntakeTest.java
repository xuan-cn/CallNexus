package org.dromara.ai.service.model;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@Tag("dev")
class GuidedLocationIntakeTest {
    private static final String ASK = "请问小区名称？";

    @Test
    void shortUnclearPlaceStaysWithTheModel() {
        var intake = intake(null);
        assertNull(intake.captureSpokenLocation("呃，厨房。", ASK));
        assertFalse(intake.values().containsKey("community"));
    }

    @Test
    void shortIndoorPlaceIsCapturedWhenTheAskedFieldIsALocation() {
        var template = new AiTicketTemplateContext(null, null, "报修", List.of(
            new AiTicketTemplateContext.Field("issue", "问题描述", "TEXTAREA", true, null, List.of()),
            new AiTicketTemplateContext.Field("place", "漏水位置", "INPUT", true, null, List.of()),
            new AiTicketTemplateContext.Field("callback", "联系电话", "INPUT", true, null, List.of())));
        var intake = new GuidedIntake(template, java.util.Set.of(), "13800138000");
        intake.collect(Map.of("issue", "家里漏水"), false);
        assertEquals("请核对：问题描述家里漏水，漏水位置卫生间，电话尾号：8000。对吗？",
            intake.captureSpokenLocation("卫生间。", "请问漏水位置？"));
        assertEquals("卫生间", intake.values().get("place"));
    }

    @Test
    void namedFieldStoresOnlyThatField() {
        var intake = intake(null);
        assertEquals("请问联系地址？", intake.captureSpokenLocation("幸福小区一号楼1单元101。", ASK));
        assertEquals("幸福小区一号楼1单元101", intake.values().get("community"));
        assertFalse(intake.values().containsKey("address"));
    }

    @Test
    void inboundNumberSkipsThePhoneQuestionAfterTheAskedAddressIsFilled() {
        var intake = intake("13800138000");
        intake.captureSpokenLocation("幸福小区一号楼1单元101。", ASK);
        String reply = intake.captureSpokenLocation("幸福小区一号楼1单元101。", "请问联系地址？");
        assertTrue(reply.contains("电话尾号：8000"));
        assertTrue(intake.confirms("正确"));
        assertFalse(intake.confirmationSpeech().contains("13800138000"));
    }

    @Test
    void questionsCorrectionsAndNewRequestsStayOutOfTheFastPath() {
        var intake = intake(null);
        assertNull(intake.captureSpokenLocation("是幸福小区吗？", ASK));
        assertNull(intake.captureSpokenLocation("幸福小区，我要投诉", ASK));
        assertNull(intake.captureSpokenLocation("不是幸福小区", ASK));
        assertNull(intake.captureSpokenLocation("幸福小区一号楼1单元101。", "请问联系电话？"));
        assertFalse(intake.values().containsKey("community"));
    }

    @Test
    void namedMissingFieldIsCapturedWithoutCallingTheModel() {
        var template = new AiTicketTemplateContext(null, null, "报修", List.of(
            new AiTicketTemplateContext.Field("issue", "问题描述", "TEXTAREA", true, null, List.of()),
            new AiTicketTemplateContext.Field("contact", "联系人", "INPUT", true, null, List.of()),
            new AiTicketTemplateContext.Field("callback", "联系电话", "INPUT", true, null, List.of())));
        var intake = new GuidedIntake(template, java.util.Set.of(), "13800138000");
        intake.collect(Map.of("issue", "家里漏水"), false);
        assertEquals("请核对：问题描述家里漏水，联系人张三，电话尾号：8000。对吗？",
            intake.captureAskedAnswer("张三", "请问联系人？"));
        assertEquals("张三", intake.values().get("contact"));
        assertNull(intake.captureAskedAnswer("我要投诉", "请问联系人？"));
    }

    private static GuidedIntake intake(String caller) {
        var template = new AiTicketTemplateContext(null, null, "报修", List.of(
            new AiTicketTemplateContext.Field("issue", "问题描述", "TEXTAREA", true, null, List.of()),
            new AiTicketTemplateContext.Field("address", "联系地址", "INPUT", true, null, List.of()),
            new AiTicketTemplateContext.Field("community", "小区名称", "INPUT", true, null, List.of()),
            new AiTicketTemplateContext.Field("callback", "联系电话", "INPUT", true, null, List.of())));
        var state = new GuidedIntake(template, java.util.Set.of(), caller);
        state.collect(Map.of("issue", "家里漏水"), false);
        return state;
    }
}
