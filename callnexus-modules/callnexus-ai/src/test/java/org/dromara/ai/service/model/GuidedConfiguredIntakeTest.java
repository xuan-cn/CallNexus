package org.dromara.ai.service.model;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

@Tag("dev")
class GuidedConfiguredIntakeTest {
    @Test
    void firstRepairUtteranceStartsCollectionFromConfiguredTopicLabel() {
        var intake = intake();
        assertEquals("请问漏水位置？", intake.startConfiguredRequest("家里漏水了。"));
        assertTrue(intake.active());
        assertEquals("家里漏水了。", intake.values().get("issue"));
        assertEquals("formal", intake.ticketKind());
    }

    @Test
    void knowledgeLiveQueryAndUnmatchedSpeechStayWithTheModel() {
        var intake = intake();
        assertNull(intake.startConfiguredRequest("漏水怎么办？"));
        assertNull(intake.startConfiguredRequest("帮我查一下水费"));
        assertNull(intake.startConfiguredRequest("家里突然没信号了"));
        assertFalse(intake.active());
    }

    @Test
    void overlappingConfiguredTopicsDoNotStartCollection() {
        var template = new AiTicketTemplateContext(null, null, "报修", List.of(
            new AiTicketTemplateContext.Field("topic", "子主题", "SELECT", true, null, List.of("leak", "burst"),
                Map.of("leak", "漏水", "burst", "爆管"), null, Map.of()),
            new AiTicketTemplateContext.Field("issue", "问题描述", "TEXTAREA", true, null, List.of()),
            new AiTicketTemplateContext.Field("place", "漏水位置", "INPUT", true, null, List.of())));
        var intake = new GuidedIntake(template, Set.of("topic"));
        assertNull(intake.startConfiguredRequest("家里漏水还爆管了"));
        assertFalse(intake.active());
    }

    private static GuidedIntake intake() {
        var template = new AiTicketTemplateContext(null, null, "报修", List.of(
            new AiTicketTemplateContext.Field("category", "工单类型", "SELECT", true, null, List.of("repair"),
                Map.of("repair", "报修"), null, Map.of()),
            new AiTicketTemplateContext.Field("topic", "子主题", "SELECT", true, null, List.of("leak", "outage"),
                Map.of("leak", "漏水", "outage", "停水"), "category", Map.of()),
            new AiTicketTemplateContext.Field("issue", "问题描述", "TEXTAREA", true, null, List.of()),
            new AiTicketTemplateContext.Field("place", "漏水位置", "INPUT", true, null, List.of()),
            new AiTicketTemplateContext.Field("callback", "联系电话", "INPUT", true, null, List.of())));
        return new GuidedIntake(template, Set.of("category", "topic"), "13800138000");
    }
}
