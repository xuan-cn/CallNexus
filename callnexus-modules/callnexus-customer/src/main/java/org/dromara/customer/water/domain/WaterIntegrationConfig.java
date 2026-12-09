package org.dromara.customer.water.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;
import org.dromara.common.encrypt.annotation.EncryptField;
import org.dromara.common.tenant.core.TenantEntity;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("cc_water_integration_config")
public class WaterIntegrationConfig extends TenantEntity {
    @TableId
    private Long id;
    /** MOCK | REAL */
    private String mode;
    private String baseUrl;
    private Integer timeoutMs;
    /** NONE | BEARER | API_KEY */
    private String authType;
    @EncryptField
    @ToString.Exclude
    private String authSecret;
    @EncryptField
    @ToString.Exclude
    private String callbackSecret;
    private String endpointsJson;
    /** 多平台连接 JSON */
    private String platformsJson;
    /** 强制转人工号码规则 JSON */
    private String forceHumanRulesJson;
    @Version
    private Integer version;
    @TableLogic
    private Boolean deleted;
}
