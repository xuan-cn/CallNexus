package org.dromara.ai.service;

import java.util.Map;

public interface AiTicketConversionService {
    Long convert(Command command);

    Long findDuplicateTicket(Long customerId, String callerNumber, Long ticketTemplateId,
                             Integer windowHours);

    record Command(Long draftId, Long customerId, String callerNumber, String sourceCallId,
                   Long ticketTemplateId, Long aiAgentId, Map<String, Object> formData,
                   String conversionMode, Long customerTemplateId, Long defaultSkillGroupId,
                   String afterCreateAction, String ticketKind, String title) {
        public Command(Long draftId, Long customerId, String callerNumber, String sourceCallId,
                       Long ticketTemplateId, Long aiAgentId, Map<String, Object> formData,
                       String conversionMode, Long customerTemplateId, Long defaultSkillGroupId, String afterCreateAction) {
            this(draftId, customerId, callerNumber, sourceCallId, ticketTemplateId, aiAgentId, formData,
                conversionMode, customerTemplateId, defaultSkillGroupId, afterCreateAction, null, null);
        }

        public Command(Long draftId, Long customerId, String callerNumber, String sourceCallId,
                       Long ticketTemplateId, Long aiAgentId, Map<String, Object> formData,
                       String conversionMode, Long customerTemplateId, Long defaultSkillGroupId,
                       String afterCreateAction, String ticketKind) {
            this(draftId, customerId, callerNumber, sourceCallId, ticketTemplateId, aiAgentId, formData,
                conversionMode, customerTemplateId, defaultSkillGroupId, afterCreateAction, ticketKind, null);
        }
    }
}
