package org.dromara.customer.water.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.tenant.core.TenantEntity;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("cc_water_query_log")
public class WaterQueryLog extends TenantEntity {
    @TableId
    private Long id;
    private String sourceCallId;
    private String phone;
    private String accountNo;
    private String queryType;
    private String district;
    private String resultCode;
    private Boolean hit;
    private Long agentUserId;
    private Integer elapsedMs;
    private String detailJson;
}
