package org.dromara.ai.domain.response;

import lombok.Data;
import java.math.BigDecimal;
import java.util.List;

@Data
public class AiAgentResponse {
    private Long id;
    private String agentCode;
    private String agentName;
    private String description;
    private Long chatModelId;
    private String chatModelName;
    private String systemPrompt;
    private String welcomeMessage;
    private String voiceTransport;
    private String voiceTransportWsUrl;
    private Boolean guidedServiceEnabled;
    private String guidedHandoffQueueCode;
    private Integer guidedFaultHandoffTimeoutSeconds;
    private Long guidedHandoffMediaId;
    private String guidedHandoffPhrases;
    private String guidedHandoffGuidance;
    private String guidedBusinessPrompt;
    private String guidedConfirmationPhrases;
    private String guidedTicketCreationMode;
    private Boolean guidedConsultationAutoCreate;
    private Long guidedConsultationTemplateId;
    private String guidedSystemInstructions;
    private String guidedDefaultBusinessPrompt;
    private Boolean bargeInEnabled;
    private Boolean openingBargeInEnabled;
    private String bargeInMode;
    private Integer bargeInGraceMs;
    private String bargeInStrategy;
    private String bargeInControlText;
    private Integer bargeInControlMaxCount;
    private Integer bargeInControlCooldownMs;
    private String retrievalMode;
    private String retrievalFailurePolicy;
    private Boolean faqLearningEnabled;
    private Long faqLearningKnowledgeBaseId;
    private Integer topK;
    private BigDecimal scoreThreshold;
    private BigDecimal faqScoreThreshold;
    private BigDecimal temperature;
    private Integer maxOutputTokens;
    private Integer historyMessageLimit;
    private Boolean systemAssistant;
    private Boolean enabled;
    private Integer version;
    private List<Long> knowledgeBaseIds;
    private List<String> knowledgeBaseNames;
}
