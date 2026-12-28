package org.dromara.customer.water.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.tenant.core.TenantEntity;

import java.math.BigDecimal;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("cc_water_opinion_rule")
public class WaterOpinionRule extends TenantEntity {
    @TableId
    private Long id;
    private String ruleName;
    private String metricCode;
    private String windowType;
    private String groupBy;
    private BigDecimal watchThreshold;
    private BigDecimal warnThreshold;
    private BigDecimal urgentThreshold;
    private BigDecimal riseRate;
    private BigDecimal minBaseline;
    private Boolean enabled;
    private String remark;
    @Version
    private Integer version;
    @TableLogic
    private Boolean deleted;
}
