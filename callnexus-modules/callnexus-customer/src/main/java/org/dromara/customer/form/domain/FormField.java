package org.dromara.customer.form.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.tenant.core.TenantEntity;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("cc_form_field")
public class FormField extends TenantEntity {
    @TableId
    private Long id;
    private Long templateId;
    private String fieldCode;
    private String fieldName;
    private FormFieldType fieldType;
    private String parentFieldCode;
    private Boolean requiredFlag;
    private Integer sortOrder;
    private Integer layoutSpan;
    private String defaultValue;
    private String placeholderText;
    private String validationRules;
    private Boolean listVisible;
    private Boolean queryEnabled;
    private FormQueryMode queryMode;
    private Integer queryOrder;
    private String fieldRemark;
    private Boolean importEnabled;
    private Boolean exportEnabled;
    private Boolean aiFillEnabled;
    private Boolean dialEnabled;
    private Boolean enabled;
    @Version
    private Integer version;
    @TableLogic
    private Boolean deleted;
}
