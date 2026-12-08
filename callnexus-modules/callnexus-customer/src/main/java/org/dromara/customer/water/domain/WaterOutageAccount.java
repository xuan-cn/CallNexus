package org.dromara.customer.water.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.tenant.core.TenantEntity;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("cc_water_outage_account")
public class WaterOutageAccount extends TenantEntity {
    @TableId
    private Long id;
    private Long noticeId;
    private String accountNo;
    private String accountName;
    private String address;
    private String remark;
    @TableLogic
    private Boolean deleted;
}
