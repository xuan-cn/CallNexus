package org.dromara.ai.domain.response;

import lombok.Data;

@Data
public class AiWorkflowVoiceExecutionResponse {
    private String executionId;
    private Long workflowId;
    private Long workflowVersionId;
    private String status;
    private String actionType;
    private String text;
    private String target;
    @com.fasterxml.jackson.annotation.JsonIgnore
    private boolean customerQuestion;
    private String waitingToken;
    private String failureMessage;
    private String playbackNodeId;
    private Integer digitCount;
    private Integer digitTimeoutSeconds;
    private java.util.Map<String, Object> playbackConfig;
}
