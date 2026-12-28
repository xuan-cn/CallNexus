package org.dromara.ai.service;

import org.dromara.ai.domain.request.AiAgentRequest;
import org.dromara.ai.domain.request.AiBusinessSubflowPreviewRequest.HistoryTurn;
import org.dromara.ai.domain.request.AiChatRequest;
import org.dromara.ai.domain.response.*;
import org.dromara.ai.service.model.GuidedIntake;
import org.dromara.ai.service.model.GuidedTurnDecision;
import java.util.List;
import java.util.function.BiConsumer;

public interface AiAgentApplicationService {
    enum PreviewMode { CHAT, GREETING, CHANGED_INTENT }

    List<AiAgentResponse> agents();
    AiAgentResponse agent(Long id);
    Long createAgent(AiAgentRequest request);
    void updateAgent(Long id, AiAgentRequest request);
    void deleteAgent(Long id);
    void setAgentEnabled(Long id, boolean enabled);
    AiConversationStartResponse startConversation(Long agentId, Long userId);
    List<AiConversationResponse> conversations(Long agentId);
    List<AiMessageResponse> messages(Long conversationId);
    void deleteConversation(Long conversationId);
    void deleteConversations(Long agentId);
    void streamChat(Long agentId, Long userId, AiChatRequest request, BiConsumer<String, Object> eventConsumer);
    void streamChatModel(Long agentId, Long userId, AiChatRequest request, BiConsumer<String, Object> eventConsumer);
    AiConversationStartResponse startRealtimeConversation(Long agentId);
    AiChatTurnResult chatOnce(Long agentId, Long conversationId, String message);
    AiChatTurnResult chatOnceInternal(Long agentId, Long conversationId, String prompt);
    AiChatTurnResult chatOnceKnowledgeOnly(Long agentId, Long conversationId, String message);
    AiChatTurnResult chatOnceModel(Long agentId, Long conversationId, String message);
    AiChatTurnResult previewMainDialogue(Long agentId, String message, List<HistoryTurn> history, PreviewMode mode);
    default GuidedTurnDecision decideGuidedTurn(Long agentId, Long conversationId, String text, GuidedIntake intake, String handoffGuidance,
                                                boolean allowSemanticConfirmation) {
        return decideGuidedTurn(agentId, conversationId, text, intake, handoffGuidance, allowSemanticConfirmation, List.of(), null, null).decision();
    }
    record GuidedTurn(GuidedTurnDecision decision, org.dromara.ai.domain.AiMessage faqQuestion,
                      Double faqScore, Double documentScore, String route) {
        public GuidedTurn(GuidedTurnDecision decision, org.dromara.ai.domain.AiMessage faqQuestion, Double faqScore, Double documentScore) {
            this(decision, faqQuestion, faqScore, documentScore, null);
        }
    }
    default GuidedTurn decideGuidedTurn(Long agentId, Long conversationId, String text, GuidedIntake intake, String handoffGuidance,
                                       boolean allowSemanticConfirmation, List<GuidedTurnDecision.Capability> capabilities,
                                       HistoryTurn previousTurn, String pendingCapabilityId) {
        return decideGuidedTurn(agentId, conversationId, text, intake, handoffGuidance, allowSemanticConfirmation,
            capabilities, previousTurn, pendingCapabilityId, null);
    }
    GuidedTurn decideGuidedTurn(Long agentId, Long conversationId, String text, GuidedIntake intake, String handoffGuidance,
                                       boolean allowSemanticConfirmation, List<GuidedTurnDecision.Capability> capabilities,
                                       HistoryTurn previousTurn, String pendingCapabilityId,
                                       java.util.function.Consumer<String> earlyReply);
    void recordGuidedReply(Long agentId, Long conversationId, String reply);
    void recordGuidedReply(Long agentId, Long conversationId, String reply, GuidedTurn turn);
    void recordGuidedExchange(Long agentId, Long conversationId, String userText, String reply);
}
