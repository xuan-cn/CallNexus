package org.dromara.customer.water.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.tenant.core.TenantEntity;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("cc_water_visit_policy")
public class WaterVisitPolicy extends TenantEntity {
    @TableId
    private Long id;
    /** 智能体回访总开关 */
    private Boolean aiEnabled;
    /** [{id,text}] */
    private String conditionsJson;
    /** REPORT | RESOLVED */
    private String triggerStage;
    /** 咨询/简易默认是否回访 */
    private Boolean simpleDefaultCallback;
    /** 正式单是否要求回访后再关闭 */
    private Boolean requireVisitBeforeClose;
    @Version
    private Integer version;
    @TableLogic
    private Boolean deleted;
}
