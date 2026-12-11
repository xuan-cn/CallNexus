package org.dromara.customer.water.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.tenant.core.TenantEntity;

import java.math.BigDecimal;
import java.util.Date;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("cc_water_arrears_outage")
public class WaterArrearsOutage extends TenantEntity {
    @TableId
    private Long id;
    private String accountNo;
    private String accountName;
    private String meterNo;
    private Integer arrearsMonths;
    private String arrearsPeriod;
    private BigDecimal arrearsAmount;
    private String address;
    private String phone;
    private String remark;
    private Date startTime;
    private Date endTime;
    /** ACTIVE | RESTORED | VOID */
    private String status;
    @TableLogic
    private Boolean deleted;
}
