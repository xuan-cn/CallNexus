package org.dromara.ai.service;

import lombok.extern.slf4j.Slf4j;
import org.dromara.ai.service.AiTicketBusinessContextProvider.ClassificationFields;
import org.dromara.ai.service.AiTicketBusinessContextProvider.ClassificationSample;
import org.dromara.ai.service.model.AiTicketTemplateContext;
import org.springframework.stereotype.Service;

import java.util.*;

@Slf4j
@Service
public class AiTicketSampleClassificationService {
    public static final String TASK_TYPE = "GUIDED_CLASSIFY";
    public static final String EVIDENCE_TYPE = "SAMPLE_CLASSIFICATION";
    private static final int MAX_CASES = 5;
    private static final double LOW_SIMILARITY_THRESHOLD = 0.65;

    public ClassificationFields fields(AiTicketBusinessContextProvider context, Long templateId, AiTicketTemplateContext template) {
        try {
            var fields = context.classificationFields(templateId);
            if (fields == null) return null;
            var category = template.fieldMap().get(fields.categoryField());
            var topic = template.fieldMap().get(fields.topicField());
            return category != null && topic != null && "SELECT".equals(category.type()) && "SELECT".equals(topic.type())
                && fields.categoryField().equals(topic.parentFieldCode()) ? fields : null;
        } catch (RuntimeException exception) {
            log.warn("Ticket draft classification configuration unavailable, templateId={}, type={}", templateId,
                exception.getClass().getSimpleName());
            return null;
        }
    }

    public Outcome classify(AiTicketBusinessContextProvider context, Long templateId, AiTicketTemplateContext template,
                            ClassificationFields fields, String summary, String callerNumber) {
        String text = excerpt(summary, callerNumber);
        if (text.isBlank()) return skipped("缺少可用于分类的问题摘要");
        try {
            var matches = context.classificationSamples(templateId, fields, text);
            var category = template.fieldMap().get(fields.categoryField());
            var topic = template.fieldMap().get(fields.topicField());
            var cases = relevantCases(matches.samples(), category, topic);
            if (cases.isEmpty()) return skipped(matches.samples().isEmpty() ? matches.message() : "没有符合当前模板且相似度为正的样本");
            if (!fields.equals(context.classificationFields(templateId))) return skipped("自动分类已关闭或字段配置已更改");
            return recommendation(text, fields, category, topic, cases);
        } catch (RuntimeException exception) {
            log.warn("Ticket draft sample classification unavailable, templateId={}, type={}", templateId,
                exception.getClass().getSimpleName());
            return skipped("样本分类暂不可用，请人工核验");
        }
    }

    static List<ClassificationSample> relevantCases(List<ClassificationSample> matches, AiTicketTemplateContext.Field category,
                                                    AiTicketTemplateContext.Field topic) {
        var pairs = new HashSet<List<String>>();
        return matches.stream().filter(row -> Double.isFinite(row.similarity()) && row.similarity() > 0 && row.similarity() <= 1)
            .filter(row -> category.options().contains(row.category()) && topic.options().contains(row.topic())
                && topic.matchesParent(row.topic(), row.category()))
            .sorted(Comparator.comparingDouble(ClassificationSample::similarity).reversed().thenComparing(ClassificationSample::id))
            .filter(row -> pairs.add(List.of(row.category(), row.topic()))).limit(MAX_CASES).toList();
    }

    static Outcome recommendation(String text, ClassificationFields fields, AiTicketTemplateContext.Field category,
                                   AiTicketTemplateContext.Field topic, List<ClassificationSample> cases) {
        var sample = cases.get(0);
        var candidates = cases.stream().map(row -> candidate(row, category, topic)).toList();
        String quote = text.substring(0, text.offsetByCodePoints(0, Math.min(160, text.codePointCount(0, text.length()))));
        var values = Map.<String, Object>of(fields.categoryField(), sample.category(), fields.topicField(), sample.topic());
        var evidence = new LinkedHashMap<>(candidates.get(0));
        evidence.put("type", EVIDENCE_TYPE);
        evidence.put("status", "SUGGESTED");
        evidence.put("quote", quote);
        evidence.put("candidates", candidates);
        return new Outcome(values, evidence);
    }

    private static Map<String, Object> candidate(ClassificationSample sample, AiTicketTemplateContext.Field category,
                                                 AiTicketTemplateContext.Field topic) {
        return Map.of(
            "sampleId", sample.id(),
            "category", category.optionLabels().getOrDefault(sample.category(), sample.category()),
            "topic", topic.optionLabels().getOrDefault(sample.topic(), sample.topic()),
            "sampleSource", Objects.requireNonNullElse(sample.source(), sample.id()),
            "similarity", Math.round(sample.similarity() * 100),
            "lowSimilarity", sample.similarity() < LOW_SIMILARITY_THRESHOLD);
    }

    static String excerpt(String summary, String callerNumber) {
        if (summary == null) return "";
        String text = callerNumber == null || callerNumber.isBlank() ? summary : summary.replace(callerNumber, "[已遮蔽]");
        text = text.replaceAll("(?:联系人|客户姓名|报修人|户名|联系电话|手机|户号|回电号码)\\s*[:：]\\s*[^，,。；;\\r\\n]+", "[已遮蔽]")
            .replaceAll("[\\d零〇一二三四五六七八九十百千-]+\\s*(?:号楼|栋|单元|室|号房|号)", "[门牌已遮蔽]")
            .replaceAll("(?<!\\d)[\\d-]{6,}[Xx]?(?!\\d)", "[编号已遮蔽]").strip();
        return text.substring(0, text.offsetByCodePoints(0, Math.min(1200, text.codePointCount(0, text.length()))));
    }

    private static Outcome skipped(String message) {
        return new Outcome(Map.of(), Map.of("type", EVIDENCE_TYPE, "status", "REVIEW", "message", message));
    }

    public record Outcome(Map<String, Object> values, Map<String, Object> evidence) { }
}
