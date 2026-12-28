package org.dromara.ai.workflow.handler;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.dromara.ai.workflow.AiWorkflowBusinessService;
import org.dromara.ai.workflow.AiWorkflowNodeContext;
import org.dromara.ai.workflow.AiWorkflowNodeHandler;
import org.dromara.ai.workflow.AiWorkflowNodeResult;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Component
public class BusinessServiceNodeHandler implements AiWorkflowNodeHandler {
    public static final String TYPE = "BUSINESS_SERVICE";
    public static final Set<String> BRANCHES = Set.of("SUCCESS", "NOT_FOUND", "NEEDS_INPUT", "TEMP_FAILURE");
    private final Map<String, AiWorkflowBusinessService> services;

    public BusinessServiceNodeHandler(List<AiWorkflowBusinessService> services) {
        this.services = services.stream().collect(Collectors.toUnmodifiableMap(service -> service.descriptor().code(), Function.identity()));
    }

    public List<AiWorkflowBusinessService.Descriptor> options() {
        return services.entrySet().stream().sorted(Map.Entry.comparingByKey()).map(entry -> entry.getValue().descriptor()).toList();
    }

    @Override
    public Set<String> nodeTypes() { return Set.of(TYPE); }

    public void validate(JsonNode config, Set<String> variables) {
        var descriptor = requireService(config).descriptor();
        validateMapping(config.path("inputs"), descriptor.inputs().keySet(), Set.of(), variables);
        validateMapping(config.path("outputs"), descriptor.outputs().keySet(), descriptor.optionalOutputs().keySet(), variables);
        var targets = new java.util.HashSet<String>();
        config.path("outputs").forEach(value -> {
            if (!targets.add(value.asText())) throw new ServiceException("业务服务输出不能映射到同一流程变量");
        });
        config.path("inputs").forEach(value -> {
            if (targets.contains(value.asText())) throw new ServiceException("业务服务输入和输出不能使用同一流程变量");
        });
    }

    private static void validateMapping(JsonNode node, Set<String> declared, Set<String> optional, Set<String> variables) {
        if (!node.isObject() || !declared.stream().allMatch(node::has)) throw new ServiceException("业务服务参数映射不完整");
        node.fields().forEachRemaining(entry -> {
            if ((!declared.contains(entry.getKey()) && !optional.contains(entry.getKey()))
                || !entry.getValue().isTextual() || !variables.contains(entry.getValue().asText())) {
                throw new ServiceException("业务服务参数必须映射到已声明的文本变量");
            }
        });
    }

    private AiWorkflowBusinessService requireService(JsonNode config) {
        var service = services.get(config.path("serviceCode").asText());
        if (service == null) throw new ServiceException("业务服务未注册");
        return service;
    }

    @Override
    public AiWorkflowNodeResult execute(AiWorkflowNodeContext context) {
        JsonNode config = context.node().path("config");
        var service = requireService(config);
        var inputs = new LinkedHashMap<String, String>();
        var updates = new LinkedHashMap<String, Object>();
        service.descriptor().inputs().keySet().forEach(key -> {
            if (context.variables().get(config.path("inputs").path(key).asText()) instanceof String value && !value.isBlank()) {
                inputs.put(key, value.strip());
            }
        });
        var outputs = new LinkedHashMap<String, String>();
        var descriptor = service.descriptor();
        config.path("outputs").fields().forEachRemaining(entry -> {
            String key = entry.getKey();
            if (descriptor.outputs().containsKey(key) || descriptor.optionalOutputs().containsKey(key)) {
                outputs.put(key, entry.getValue().asText());
            }
        });
        outputs.values().forEach(target -> updates.put(target, ""));
        if (inputs.size() < service.descriptor().inputs().size()) {
            return new AiWorkflowNodeResult("CONTINUE", "NEEDS_INPUT", null, null, updates);
        }
        String branch = "TEMP_FAILURE";
        if (SubflowReturnNodeHandler.VOICE_CHANNEL.equals(context.channelType())) {
            try {
                var result = service.query(Map.copyOf(inputs));
                branch = result.status().name();
                if (result.status() == AiWorkflowBusinessService.Status.SUCCESS) {
                    outputs.forEach((key, target) -> updates.put(target, result.outputs().getOrDefault(key, "")));
                }
            } catch (RuntimeException exception) {
                if (Thread.currentThread().isInterrupted() || exception instanceof java.util.concurrent.CancellationException) {
                    throw exception;
                }
                branch = "TEMP_FAILURE";
                outputs.values().forEach(target -> updates.put(target, ""));
                var stack = exception.getStackTrace();
                log.warn("Workflow business service failed: code={}, callId={}, branch={}, errorType={}, source={}",
                    descriptor.code(), context.businessCallId(), branch, exception.getClass().getSimpleName(),
                    stack.length == 0 ? "unknown" : stack[0]);
            }
        }
        return new AiWorkflowNodeResult("CONTINUE", branch, null, null, updates);
    }
}
