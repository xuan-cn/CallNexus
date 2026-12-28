package org.dromara.ai.service.model;

import java.util.List;
import java.util.Map;

public record AiTicketTemplateContext(
    Long customerId,
    String customerProfile,
    String templateName,
    List<Field> fields,
    String phoneField,
    String regionField
) {
    public AiTicketTemplateContext(Long customerId, String customerProfile, String templateName, List<Field> fields) {
        this(customerId, customerProfile, templateName, fields, null, null);
    }
    public record Field(String code, String name, String type, boolean required,
                        Object defaultValue, List<String> options, Map<String, String> optionLabels,
                        String parentFieldCode, Map<String, List<String>> allowedParentValues) {
        public Field(String code, String name, String type, boolean required, Object defaultValue, List<String> options) {
            this(code, name, type, required, defaultValue, options, Map.of(), null, Map.of());
        }

        public boolean matchesParent(Object value, Object parentValue) {
            return parentFieldCode == null || (value != null && parentValue != null
                && allowedParentValues.getOrDefault(String.valueOf(value), List.of()).contains(String.valueOf(parentValue)));
        }
    }

    public Map<String, Field> fieldMap() {
        return fields.stream().collect(java.util.stream.Collectors.toMap(Field::code, value -> value));
    }
}
