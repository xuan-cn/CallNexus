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
    /** 水表编号 */
    private String meterNo;
    private String address;
    /** 联系电话 */
    private String phone;
    /** 欠费月数 */
    private Integer arrearsMonths;
    /** 欠费周期，如 202606-202608 */
    private String arrearsPeriod;
    /** 欠费合计 */
    private java.math.BigDecimal arrearsAmount;
    private String remark;
    @TableLogic
    private Boolean deleted;
}
