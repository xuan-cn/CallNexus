package org.dromara.customer.form.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.SpringUtils;
import org.dromara.customer.form.domain.FormBusinessType;
import org.dromara.customer.form.domain.FormField;
import org.dromara.customer.form.domain.FormFieldOption;
import org.dromara.customer.form.domain.FormFieldType;
import org.dromara.customer.form.domain.FormTemplate;
import org.dromara.customer.form.mapper.FormFieldMapper;
import org.dromara.customer.form.mapper.FormFieldOptionMapper;
import org.dromara.customer.form.mapper.FormSubmissionMapper;
import org.dromara.customer.form.mapper.FormTemplateMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("dev")
class DynamicFormSelectDependencyTest {
    private final FormTemplateMapper templates = mock(FormTemplateMapper.class);
    private final FormFieldMapper fields = mock(FormFieldMapper.class);
    private final FormFieldOptionMapper options = mock(FormFieldOptionMapper.class);
    private final DynamicFormSubmissionServiceImpl service = new DynamicFormSubmissionServiceImpl(
        templates, fields, options, mock(FormSubmissionMapper.class));
    private final FormField child = field(2L, "topic");

    @BeforeAll
    static void configureJson() {
        var factory = new DefaultListableBeanFactory();
        factory.registerSingleton("objectMapper", new ObjectMapper());
        new SpringUtils().postProcessBeanFactory(factory);
    }

    @BeforeEach
    void configureFields() {
        var template = new FormTemplate();
        template.setEnabled(true);
        template.setBusinessType(FormBusinessType.TICKET);
        when(templates.selectById(1L)).thenReturn(template);
        child.setParentFieldCode("category");
        when(fields.selectList(any())).thenReturn(List.of(child, field(3L, "category")));
        when(options.selectList(any())).thenReturn(
            List.of(option("LEAK", "[\"REPAIR\"]"), option("NO_WATER", "[\"REPAIR\",\"COMPLAINT\"]")),
            List.of(option("REPAIR", null), option("COMPLAINT", null)));
    }

    @Test
    void sharedTopicIsAllowedForSecondCategory() {
        assertDoesNotThrow(() -> validate(Map.of("category", "COMPLAINT", "topic", "NO_WATER")));
    }

    @Test
    void knownOptionsWithWrongCombinationAreRejected() {
        assertThrows(ServiceException.class, () -> validate(Map.of("category", "COMPLAINT", "topic", "LEAK")));
    }

    @Test
    void childCannotBeSubmittedWithoutParent() {
        assertThrows(ServiceException.class, () -> validate(Map.of("topic", "LEAK")));
    }

    @Test
    void oldUnlinkedSelectRemainsIndependent() {
        child.setParentFieldCode(null);
        assertDoesNotThrow(() -> validate(Map.of("topic", "LEAK")));
    }

    private void validate(Map<String, Object> values) {
        service.validate(1L, FormBusinessType.TICKET, values);
    }

    private static FormField field(Long id, String code) {
        var field = new FormField();
        field.setId(id);
        field.setFieldCode(code);
        field.setFieldName(code);
        field.setFieldType(FormFieldType.SELECT);
        return field;
    }

    private static FormFieldOption option(String value, String parents) {
        var option = new FormFieldOption();
        option.setOptionValue(value);
        option.setParentOptionValuesJson(parents);
        return option;
    }
}
