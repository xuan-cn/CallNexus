package org.dromara.ai.domain.response;

import lombok.Data;
import org.dromara.ai.domain.AiTurnTrace;

import java.time.LocalDateTime;

@Data
public class AiCallTurnResponse {
    private Long id;
    private Integer sequenceNo;
    private LocalDateTime recognizedAt;
    private String userText;
    private String assistantText;
    private String turnState;
    private String answerSource;
    private AiTurnTrace handlingTrace;
}
