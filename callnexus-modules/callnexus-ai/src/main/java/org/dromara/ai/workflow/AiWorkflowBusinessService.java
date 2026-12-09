package org.dromara.ai.workflow;

import java.util.Map;

/** A registered, read-only business operation for a published voice subflow. */
public interface AiWorkflowBusinessService {
    record Descriptor(String code, String name, Map<String, String> inputs, Map<String, String> outputs) {}

    enum Status { SUCCESS, NOT_FOUND, NEEDS_INPUT, TEMP_FAILURE }

    record Result(Status status, Map<String, String> outputs) {
        public Result(Status status) { this(status, Map.of()); }
    }

    Descriptor descriptor();

    Result query(Map<String, String> inputs);
}
