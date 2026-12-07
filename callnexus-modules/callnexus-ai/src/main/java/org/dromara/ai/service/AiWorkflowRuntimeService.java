package org.dromara.ai.service;

import org.dromara.ai.domain.request.AiWorkflowTestInputRequest;
import org.dromara.ai.domain.request.AiWorkflowTestStartRequest;
import org.dromara.ai.domain.response.AiWorkflowTestExecutionResponse;
import org.dromara.ai.domain.response.AiWorkflowVoiceExecutionResponse;
import org.dromara.ai.domain.response.AiChatTurnResult;
import org.dromara.ai.service.model.AiBusinessCapabilitySnapshot;

import java.util.Map;
import java.util.Optional;

public interface AiWorkflowRuntimeService {
    AiWorkflowTestExecutionResponse startTest(Long workflowId, AiWorkflowTestStartRequest request);
    AiWorkflowTestExecutionResponse startSubflowPreview(Long workflowId, String definitionHash, AiWorkflowTestStartRequest request);
    AiWorkflowTestExecutionResponse startBoundSubflowPreview(Long workflowId, Long versionId, AiWorkflowTestStartRequest request,
                                                             AiBusinessCapabilitySnapshot capability);
    AiBusinessCapabilitySnapshot boundSubflowPreviewSnapshot(String executionId);
    AiWorkflowTestExecutionResponse resumeSubflowPreview(String executionId, AiWorkflowTestInputRequest request, Map<String, Object> values);
    AiWorkflowTestExecutionResponse clarifySubflowPreview(String executionId, String inputId, String waitingToken);
    AiWorkflowTestExecutionResponse cancelSubflowPreview(String executionId, String waitingToken);
    AiWorkflowTestExecutionResponse input(String executionId, AiWorkflowTestInputRequest request);
    AiWorkflowTestExecutionResponse execution(String executionId);
    Optional<AiWorkflowVoiceExecutionResponse> startVoice(Long agentId, String businessCallId, String sceneType,
                                                          Map<String, Object> variables);
    AiWorkflowVoiceExecutionResponse voiceInput(String executionId, String inputId, String text);
    AiWorkflowVoiceExecutionResponse voiceDigits(String executionId, String waitingToken, String digits);
    AiWorkflowVoiceExecutionResponse voiceSignal(String executionId, String inputId, String signal);
    void voiceStreamCompleted(String executionId, AiChatTurnResult result);
    AiWorkflowVoiceExecutionResponse voiceTtsCompleted(String executionId);
    void terminate(String executionId, String reason);
}
