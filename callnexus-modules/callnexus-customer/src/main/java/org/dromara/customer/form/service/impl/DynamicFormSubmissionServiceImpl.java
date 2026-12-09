package org.dromara.customer.form.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.customer.form.domain.FormBusinessType;
import org.dromara.customer.form.domain.FormField;
import org.dromara.customer.form.domain.FormFieldOption;
import org.dromara.customer.form.domain.FormFieldType;
import org.dromara.customer.form.domain.FormSubmission;
import org.dromara.customer.form.domain.FormTemplate;
import org.dromara.customer.form.mapper.FormFieldMapper;
import org.dromara.customer.form.mapper.FormFieldOptionMapper;
import org.dromara.customer.form.mapper.FormSubmissionMapper;
import org.dromara.customer.form.mapper.FormTemplateMapper;
import org.dromara.customer.form.service.DynamicFormSubmissionService;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class DynamicFormSubmissionServiceImpl implements DynamicFormSubmissionService {
    private static final Set<FormFieldType> OPTION_TYPES =
        Set.of(FormFieldType.RADIO, FormFieldType.CHECKBOX, FormFieldType.SELECT, FormFieldType.MULTI_SELECT);
    private static final Set<FormFieldType> MULTI_VALUE_TYPES =
        Set.of(FormFieldType.CHECKBOX, FormFieldType.MULTI_SELECT);

    private final FormTemplateMapper templateMapper;
    private final FormFieldMapper fieldMapper;
    private final FormFieldOptionMapper optionMapper;
    private final FormSubmissionMapper submissionMapper;

    @Override
    public void validateAndSave(Long templateId, FormBusinessType businessType, Long businessId, Map<String, Object> formData) {
        if (templateId == null) return;
        Map<String, Object> values = sanitizeFormData(templateId, businessType, formData);

        FormSubmission submission = submissionMapper.selectOne(new LambdaQueryWrapper<FormSubmission>()
            .eq(FormSubmission::getBusinessType, businessType)
            .eq(FormSubmission::getBusinessId, businessId)
            .last("LIMIT 1"));
        boolean creating = submission == null;
        if (creating) submission = new FormSubmission();
        submission.setTemplateId(templateId);
        submission.setBusinessType(businessType);
        submission.setBusinessId(businessId);
        submission.setFormData(JsonUtils.toJsonString(values));
        if (creating) {
            submissionMapper.insert(submission);
        } else {
            submissionMapper.updateById(submission);
        }
    }

    @Override
    public void validate(Long templateId, FormBusinessType businessType, Map<String, Object> formData) {
        sanitizeFormData(templateId, businessType, formData);
    }

    /** 丢弃模板外未知键后做必填校验；坐席弹屏附带的业务元数据不再导致整单失败 */
    private Map<String, Object> sanitizeFormData(Long templateId, FormBusinessType businessType, Map<String, Object> formData) {
        FormTemplate template = templateMapper.selectById(templateId);
        if (template == null || !Boolean.TRUE.equals(template.getEnabled()) || template.getBusinessType() != businessType) {
            throw new ServiceException("表单模板不存在或已停用");
        }
        Map<String, Object> values = formData == null
            ? new java.util.LinkedHashMap<>()
            : new java.util.LinkedHashMap<>(formData);
        List<FormField> fields = fieldMapper.selectList(new LambdaQueryWrapper<FormField>()
            .eq(FormField::getTemplateId, templateId).eq(FormField::getEnabled, true));
        Set<String> fieldCodes = fields.stream().map(FormField::getFieldCode).collect(Collectors.toSet());
        values.keySet().removeIf(code -> !fieldCodes.contains(code));
        for (FormField field : fields) {
            validateField(field, values);
        }
        return values;
    }

    @Override
    @SuppressWarnings("unchecked")
    public Map<String, Object> getFormData(FormBusinessType businessType, Long businessId) {
        FormSubmission submission = selectLatestSubmission(businessType, businessId);
        if (submission == null) return Map.of();
        Map<String, Object> data = JsonUtils.parseObject(submission.getFormData(), Map.class);
        return data == null ? Map.of() : data;
    }

    @Override
    public Long getLatestTemplateId(FormBusinessType businessType, Long businessId) {
        FormSubmission submission = selectLatestSubmission(businessType, businessId);
        return submission == null ? null : submission.getTemplateId();
    }

    @Override
    @SuppressWarnings("unchecked")
    public Map<Long, Map<String, Object>> getFormData(FormBusinessType businessType, Collection<Long> businessIds) {
        if (businessIds == null || businessIds.isEmpty()) return Map.of();
        return submissionMapper.selectList(new LambdaQueryWrapper<FormSubmission>()
                .eq(FormSubmission::getBusinessType, businessType)
                .in(FormSubmission::getBusinessId, businessIds)
                .orderByDesc(FormSubmission::getCreateTime))
            .stream()
            .collect(Collectors.toMap(FormSubmission::getBusinessId, submission -> {
                Map<String, Object> data = JsonUtils.parseObject(submission.getFormData(), Map.class);
                return data == null ? Map.of() : data;
            }, (latest, ignored) -> latest));
    }

    @Override
    public void delete(FormBusinessType businessType, Long businessId) {
        submissionMapper.delete(new LambdaQueryWrapper<FormSubmission>()
            .eq(FormSubmission::getBusinessType, businessType)
            .eq(FormSubmission::getBusinessId, businessId));
    }

    private FormSubmission selectLatestSubmission(FormBusinessType businessType, Long businessId) {
        return submissionMapper.selectOne(new LambdaQueryWrapper<FormSubmission>()
            .eq(FormSubmission::getBusinessType, businessType)
            .eq(FormSubmission::getBusinessId, businessId)
            .orderByDesc(FormSubmission::getCreateTime)
            .last("LIMIT 1"));
    }

    private void validateField(FormField field, Map<String, Object> values) {
        Object value = values.get(field.getFieldCode());
        if (Boolean.TRUE.equals(field.getRequiredFlag()) && isEmpty(value)) {
            throw new ServiceException("错误，请检查必填字段是否填写:" + field.getFieldName());
        }
        if (!isEmpty(value) && field.getFieldType() == FormFieldType.FILE) {
            validateFileValue(field, value);
        }
        if (isEmpty(value) || !OPTION_TYPES.contains(field.getFieldType())) return;
        List<FormFieldOption> options = optionMapper.selectList(new LambdaQueryWrapper<FormFieldOption>()
            .eq(FormFieldOption::getFieldId, field.getId()).eq(FormFieldOption::getEnabled, true));
        Set<String> allowedValues = options.stream().map(FormFieldOption::getOptionValue).collect(Collectors.toSet());
        Collection<?> submittedValues = MULTI_VALUE_TYPES.contains(field.getFieldType())
            ? requireCollection(value, field.getFieldCode()) : List.of(value);
        if (submittedValues.stream().map(String::valueOf).anyMatch(item -> !allowedValues.contains(item))) {
            throw new ServiceException("表单字段选项值不合法：" + field.getFieldName());
        }
        if (field.getParentFieldCode() != null && !matchesParentOption(options, value, values.get(field.getParentFieldCode()))) {
            throw new ServiceException("表单字段与上级选项不匹配：" + field.getFieldName());
        }
    }

    static boolean matchesParentOption(List<FormFieldOption> options, Object value, Object parentValue) {
        return parentValue != null && options.stream().anyMatch(option ->
            option.getOptionValue().equals(String.valueOf(value)) && option.getParentOptionValuesJson() != null
                && JsonUtils.parseArray(option.getParentOptionValuesJson(), String.class).contains(String.valueOf(parentValue)));
    }

    private Collection<?> requireCollection(Object value, String fieldCode) {
        if (value instanceof Collection<?> collection) return collection;
        throw new ServiceException("表单字段必须是数组：" + fieldCode);
    }

    private void validateFileValue(FormField field, Object value) {
        if (!(value instanceof String ossIds) || !ossIds.matches("\\d+(,\\d+)*")) {
            throw new ServiceException("附件字段值不合法：" + field.getFieldName());
        }
        if (ossIds.split(",").length > 5) {
            throw new ServiceException("附件数量不能超过5个：" + field.getFieldName());
        }
    }

    private boolean isEmpty(Object value) {
        return value == null || value instanceof String text && text.isBlank()
            || value instanceof Collection<?> collection && collection.isEmpty();
    }
}
