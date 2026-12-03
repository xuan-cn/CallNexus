package org.dromara.ai.service.impl;

import org.dromara.ai.service.model.AiTicketTemplateContext;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

@Tag("dev")
class AiTicketDraftSelectDependencyTest {
    private final AiTicketTemplateContext template = new AiTicketTemplateContext(null, null, "工单模板", List.of(
        new AiTicketTemplateContext.Field("category", "类别", "SELECT", true, null, List.of("repair", "complaint")),
        new AiTicketTemplateContext.Field("topic", "子主题", "SELECT", true, null, List.of("leak", "no_water"),
            Map.of("leak", "管道漏水", "no_water", "无水"),
            "category", Map.of("leak", List.of("repair"), "no_water", List.of("repair", "complaint")))));

    @Test
    void allowsTopicSharedByTwoCategories() {
        assertEquals(List.of(), AiTicketDraftGenerator.incompatibleSelections(template,
            Map.of("category", "complaint", "topic", "no_water")));
    }

    @Test
    void rejectsIndividuallyValidButIncompatibleValues() {
        assertEquals(List.of("topic"), AiTicketDraftGenerator.incompatibleSelections(template,
            Map.of("category", "complaint", "topic", "leak")));
    }

    @Test
    void rejectsTopicWithoutCategoryButAllowsBlankForReview() {
        assertEquals(List.of("topic"), AiTicketDraftGenerator.incompatibleSelections(template, Map.of("topic", "leak")));
        assertEquals(List.of(), AiTicketDraftGenerator.incompatibleSelections(template, Map.of("topic", "")));
    }
}
