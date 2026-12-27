package org.dromara.ai.domain;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.dromara.ai.domain.response.AiWorkflowNodeTraceResponse;
import org.dromara.ai.domain.response.AiWorkflowTestExecutionResponse;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

@Tag("dev")
class AiTurnTraceTest {
    @Test
    void configuredPathOverridesPredictionWithoutCollectingCustomerData() {
        var trace = new AiTurnTrace();
        trace.classify("12345678", "MODEL");
        assertThat(trace.getBusinessPath()).isNull();
        trace.classify("咨询 > 进度", "MODEL");
        trace.configure("直接触发：查进度\n业务路径：业务咨询＞进度查询");
        assertThat(trace.getBusinessPath()).isEqualTo("业务咨询 > 进度查询");
        assertThat(trace.getCategorySource()).isEqualTo("CONFIG");
    }

    @Test
    void carriesOnlyNewNodesAndNoRawParametersAcrossTurns() throws Exception {
        var old = new AiWorkflowTestExecutionResponse();
        old.setExecutionId("x");
        var first = new AiWorkflowNodeTraceResponse();
        old.setTraces(List.of(first));
        var current = new AiWorkflowTestExecutionResponse();
        current.setExecutionId("x");
        var second = new AiWorkflowNodeTraceResponse();
        second.setNodeName("查询");
        second.setInputSummary("sensitive");
        second.setBranchValue("12345678");
        current.setTraces(List.of(first, second));
        var trace = new AiTurnTrace();
        trace.recordExecution(current, old);
        var mapper = new ObjectMapper();
        String json = mapper.writeValueAsString(trace);
        assertThat(json).doesNotContain("sensitive", "12345678");
        assertThat(mapper.readValue(json, AiTurnTrace.class).getNodes()).hasSize(1);
        current.setExecutionId("y");
        trace.recordExecution(current, old);
        assertThat(trace.getNodes()).hasSize(2);
    }
}
