package org.dromara.ai.domain.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class AiChatRequest {
    private Long conversationId;
    @com.fasterxml.jackson.annotation.JsonIgnore
    private boolean internalPrompt;
    @NotBlank @Size(max = 8000) private String message;
}
