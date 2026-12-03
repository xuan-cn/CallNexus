package org.dromara.ai.service;

import org.dromara.ai.service.model.AiTicketTemplateContext;
import java.util.List;

public interface AiTicketBusinessContextProvider {
    AiTicketTemplateContext load(Long ticketTemplateId, String callerNumber);
    boolean hasFormalTicket(String businessCallId);
    boolean writeCustomerSummary(Long customerId, Long templateId, String fieldCode, String summary);

    default ClassificationFields classificationFields(Long templateId) { return null; }
    default ClassificationMatches classificationSamples(Long templateId, ClassificationFields fields, String text) {
        return new ClassificationMatches("暂无可用样本", List.of());
    }

    record ClassificationFields(String categoryField, String topicField) { }
    record ClassificationSample(String id, String source, String category, String topic, double similarity) { }
    record ClassificationMatches(String message, List<ClassificationSample> samples) { }
}
