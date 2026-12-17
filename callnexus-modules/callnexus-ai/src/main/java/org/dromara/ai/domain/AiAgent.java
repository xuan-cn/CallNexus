package org.dromara.ai.domain;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.tenant.core.TenantEntity;
import java.math.BigDecimal;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("cc_ai_agent")
public class AiAgent extends TenantEntity {
    @TableId private Long id;
    private String agentCode;
    private String agentName;
    private String description;
    private Long chatModelId;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long ticketAnalysisModelId;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer ticketAnalysisMaxTokens;
    private Boolean ticketAnalysisFallback;
    private String systemPrompt;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String welcomeMessage;
    private String voiceTransport;
    private String voiceTransportWsUrl;
    private Boolean guidedServiceEnabled;
    private String guidedHandoffQueueCode;
    private Integer guidedFaultHandoffTimeoutSeconds;
    private String guidedCallPolicyJson;
    private Long guidedHandoffMediaId;
    private String guidedHandoffPhrases;
    private String guidedHandoffGuidance;
    private String guidedBusinessPrompt;
    private String guidedConfirmationPhrases;
    private String guidedTicketCreationMode;
    private Boolean guidedConsultationAutoCreate;
    private Long guidedConsultationTemplateId;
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
    @Version private Integer version;
    @TableLogic private Boolean deleted;
}
