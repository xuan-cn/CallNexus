package org.dromara.ai.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.dromara.ai.service.AiTicketBusinessContextProvider.ClassificationFields;
import org.dromara.ai.service.AiTicketBusinessContextProvider.ClassificationSample;
import org.dromara.ai.service.model.AiTicketTemplateContext;
import org.dromara.ai.service.model.GuidedIntake;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

@Tag("dev")
class AiTicketSampleClassificationServiceTest {
    private final AiTicketTemplateContext.Field category = new AiTicketTemplateContext.Field(
        "kind", "工单类别", "SELECT", true, null, List.of("repair", "complaint"));
    private final AiTicketTemplateContext.Field topic = new AiTicketTemplateContext.Field(
        "subject", "子主题", "SELECT", true, null, List.of("leak", "service"),
        Map.of("leak", "表井漏水", "service", "服务态度"), "kind",
        Map.of("leak", List.of("repair"), "service", List.of("complaint")));
    private final ClassificationFields fields = new ClassificationFields(category.code(), topic.code());

    @Test
    void ranksDistinctLegalPairsAndIgnoresOldTemplateMappings() {
        var samples = List.of(sample("0", "complaint", "leak", 0.99),
            sample("1", "repair", "leak", 0.90), sample("2", "repair", "leak", 0.94),
            sample("3", "complaint", "service", 0.75), sample("4", "repair", "leak", 0.49));
        assertEquals(List.of("2", "3"), AiTicketSampleClassificationService.relevantCases(samples, category, topic)
            .stream().map(ClassificationSample::id).toList());
    }

    @Test
    void onlyKnownSampleAndVerbatimCurrentEvidenceCanPopulateFields() throws Exception {
        var choices = Map.of("1", sample("90", "repair", "leak", 0.91));
        var mapper = new ObjectMapper();
        var accepted = AiTicketSampleClassificationService.decision(
            mapper.readTree("{\"ref\":\"1\",\"quote\":\"表井持续漏水\"}"), "用户说表井持续漏水", fields, category, topic, choices);
        assertEquals(Map.of("kind", "repair", "subject", "leak"), accepted.values());
        assertEquals("XLSX:90", accepted.evidence().get("sampleSource"));
        var badQuote = AiTicketSampleClassificationService.decision(
            mapper.readTree("{\"ref\":\"1\",\"quote\":\"道路冒水\"}"), "用户说表井持续漏水", fields, category, topic, choices);
        assertTrue(badQuote.values().isEmpty());
        var inventedRef = AiTicketSampleClassificationService.decision(
            mapper.readTree("{\"ref\":\"9\",\"quote\":\"表井持续漏水\"}"), "用户说表井持续漏水", fields, category, topic, choices);
        assertTrue(inventedRef.values().isEmpty());
    }

    @Test
    void guidedCallCollectsOnlyFactsButAuditStillShowsClassificationAsMissing() {
        var facts = new AiTicketTemplateContext.Field("detail", "描述", "TEXTAREA", true, null, List.of());
        var intake = new GuidedIntake(new AiTicketTemplateContext(null, null, "模板", List.of(category, topic, facts)),
            Set.of("kind", "subject"));
        assertEquals(List.of("detail"), intake.collectionFields().stream().map(AiTicketTemplateContext.Field::code).toList());
        intake.collect(Map.of("kind", "repair", "subject", "leak", "detail", "表井漏水"), true);
        assertEquals(Map.of("detail", "表井漏水"), intake.values());
        assertTrue(intake.missing().isEmpty());
        assertEquals(List.of("kind", "subject"), intake.reviewMissing());
        assertNotNull(intake.confirmationSpeech());
    }

    @Test
    void classifierExcerptMasksCommonIdentifiersAndKeepsServiceFacts() {
        String summary = AiTicketSampleClassificationService.excerpt("联系人：张三，阳光花园11号楼2单元，回拨13800138000，表井漏水", "13800138000");
        assertFalse(summary.contains("张三"));
        assertFalse(summary.contains("13800138000"));
        assertFalse(summary.contains("11号楼"));
        assertTrue(summary.contains("表井漏水"));
    }

    private static ClassificationSample sample(String id, String category, String topic, double score) {
        return new ClassificationSample(id, "XLSX:" + id, category, topic, score);
    }
}
