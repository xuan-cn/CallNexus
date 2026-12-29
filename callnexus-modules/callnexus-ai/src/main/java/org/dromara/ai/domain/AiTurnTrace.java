package org.dromara.ai.domain;

import lombok.Data;
import org.dromara.ai.domain.response.AiWorkflowTestExecutionResponse;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

@Data
public class AiTurnTrace {
    private String route;
    private String action;
    private String businessPath;
    private String categorySource;
    private String capabilityName;
    private String executionId;
    private String result;
    private String handoffReason;
    private List<Node> nodes;

    public record Node(String name, String status, String branch, Long durationMs) {}

    public void classify(String path, String source) {
        String normalized = normalizePath(path);
        if (normalized == null) return;
        businessPath = normalized;
        categorySource = source;
    }

    public static String normalizePath(String path) {
        if (path == null || path.isBlank() || path.length() > 128) return null;
        String[] labels = path.strip().split("[>＞]", -1);
        if (labels.length > 4 || Arrays.stream(labels).anyMatch(label ->
            !label.strip().matches("[\\p{L} ·、（）()/-]{1,30}") || label.isBlank())) return null;
        return String.join(" > ", Arrays.stream(labels).map(String::strip).toList());
    }

    public static String configuredPath(String guidance) {
        if (guidance == null) return null;
        return guidance.lines().map(String::strip).filter(line -> line.startsWith("业务路径：") || line.startsWith("业务路径:"))
            .findFirst().map(line -> normalizePath(line.substring("业务路径：".length()))).orElse(null);
    }

    public void configure(String guidance) {
        classify(configuredPath(guidance), "CONFIG");
    }

    public void recordExecution(AiWorkflowTestExecutionResponse execution, AiWorkflowTestExecutionResponse previous) {
        if (execution == null) return;
        executionId = execution.getExecutionId();
        // 引擎返回的是整个执行实例的历史，只展示本轮追加的节点。
        int offset = previous != null && Objects.equals(executionId, previous.getExecutionId())
            && previous.getTraces() != null ? previous.getTraces().size() : 0;
        if (execution.getTraces() == null) return;
        nodes = execution.getTraces().stream().skip(offset).map(node -> new Node(
            node.getNodeName() == null ? node.getNodeType() : node.getNodeName(), node.getStatus(),
            node.getBranchValue() != null && node.getBranchValue().matches("[A-Z_]{1,48}") ? node.getBranchValue() : null,
            node.getDurationMs())).toList();
    }
}
