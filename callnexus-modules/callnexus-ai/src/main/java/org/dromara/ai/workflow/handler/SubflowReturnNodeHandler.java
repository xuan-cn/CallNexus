package org.dromara.ai.workflow.handler;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.dromara.ai.workflow.AiWorkflowNodeContext;
import org.dromara.ai.workflow.AiWorkflowNodeHandler;
import org.dromara.ai.workflow.AiWorkflowNodeResult;
import org.dromara.ai.workflow.AiWorkflowTemplateResolver;
import org.dromara.ai.workflow.SubflowReplyGenerator;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
@RequiredArgsConstructor
public class SubflowReturnNodeHandler implements AiWorkflowNodeHandler {
    public static final String SCENE = "BUSINESS_SUBFLOW";
    public static final String VOICE_CHANNEL = "VOICE_SUBFLOW";
    public static final String TYPE = "SUBFLOW_RETURN";
    public static final String RESULT_KEY = "workflow.subflowResult";
    public static final String WAIT_STATUS = "WAITING_SUBFLOW_INPUT";
    public static final String WAIT_TYPE = "SUBFLOW_INPUT";
    public static final Set<String> RESUME_NODE_TYPES = Set.of("CONDITION", "SET_VARIABLE", BusinessServiceNodeHandler.TYPE);
    public static final Set<String> SUPPORTED_NODES = Set.of("START", "CONDITION", "SET_VARIABLE", "DTMF_CAPTURE",
        SpokenDigitCapture.TYPE, BusinessServiceNodeHandler.TYPE, TYPE);
    private static final Set<String> STATUSES = Set.of("SUCCESS", "NOT_FOUND", "TEMP_FAILURE", "HANDOFF_REQUIRED", "NEEDS_INPUT");
    private final AiWorkflowTemplateResolver resolver;
    private final SubflowReplyGenerator replies;

    @Override
    public Set<String> nodeTypes() { return Set.of(TYPE); }

    public static void validate(JsonNode config, Set<String> variables) {
        String status = config.path("returnStatus").asText();
        if (!STATUSES.contains(status)) throw new ServiceException("请选择有效的子流程返回状态");
        if ("NEEDS_INPUT".equals(status) && (config.path("missingField").asText().isBlank()
            || !variables.containsAll(inputFields(config)) || inputFields(config).size() > 5)) {
            throw new ServiceException("缺参数时须选择已声明的流程变量");
        }
        if (config.path("returnText").asText().length() > 1000) throw new ServiceException("返回说明不能超过 1000 字符");
        if ("SUCCESS".equals(status) && "AI".equals(config.path("replyMode").asText())) {
            if (!variables.contains(config.path("replyReference").asText())) throw new ServiceException("请选择播报参考文本变量");
            if (config.path("replyPrompt").asText().isBlank()) throw new ServiceException("请填写 AI 播报提示词");
            if (config.path("returnText").asText().isBlank()) throw new ServiceException("请填写 AI 播报兜底话术");
        }
    }

    public static List<String> inputFields(JsonNode config) {
        Set<String> fields = new LinkedHashSet<>();
        fields.add(config.path("missingField").asText());
        JsonNode alternatives = config.path("alternativeFields");
        if (alternatives.isArray()) alternatives.forEach(field -> fields.add(field.asText()));
        return List.copyOf(fields);
    }

    @Override
    public AiWorkflowNodeResult execute(AiWorkflowNodeContext context) {
        if (!Set.of("TEST", VOICE_CHANNEL).contains(context.channelType())) {
            throw new ServiceException("返回主对话仅可用于业务子流程");
        }
        JsonNode config = context.node().path("config");
        String status = config.path("returnStatus").asText();
        if (!STATUSES.contains(status)) throw new ServiceException("无效的子流程返回状态");
        String missing = config.path("missingField").asText();
        if ("NEEDS_INPUT".equals(status) && missing.isBlank()) throw new ServiceException("未配置缺失字段");
        String details = resolver.resolve(config.path("returnText").asText(), context.variables());
        if ("SUCCESS".equals(status) && "AI".equals(config.path("replyMode").asText())
            && VOICE_CHANNEL.equals(context.channelType())
            && context.variables().get(config.path("replyReference").asText()) instanceof String reference) {
            details = replies.generate(context.aiAgentId(), config.path("replyPrompt").asText(), reference, details);
        }
        var result = Map.of("status", status, "details", details,
            "missingFields", "NEEDS_INPUT".equals(status) ? inputFields(config) : List.of());
        boolean pause = "NEEDS_INPUT".equals(status) && !config.path("resumeNodeId").asText().isBlank();
        return new AiWorkflowNodeResult(pause ? WAIT_STATUS : "COMPLETED", null, null, null, Map.of(RESULT_KEY, result));
    }
}
