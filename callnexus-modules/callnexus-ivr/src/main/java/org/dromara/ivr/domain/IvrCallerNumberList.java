package org.dromara.ivr.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.tenant.core.TenantEntity;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("cc_ivr_caller_number_list")
public class IvrCallerNumberList extends TenantEntity {
    @TableId
    private Long id;
    private String name;
    private String callerNumbers;
    private Boolean enabled;
}
