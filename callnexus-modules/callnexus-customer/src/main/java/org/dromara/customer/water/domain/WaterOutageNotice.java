package org.dromara.customer.water.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.tenant.core.TenantEntity;

import java.math.BigDecimal;
import java.util.Date;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("cc_water_outage_notice")
public class WaterOutageNotice extends TenantEntity {
    @TableId
    private Long id;
    /** PLANNED | TEMPORARY | ARREARS */
    private String templateCode;
    /** REPAIR_VALVE | BOOSTER_CLEAN */
    private String subTemplate;
    private String title;
    private String reason;
    private String sourceUnit;
    private Date startTime;
    private Date endTime;
    private BigDecimal expectedHours;
    private String impactScope;
    private String geomJson;
    private String emergencyPointsJson;
    /** planned announce body text */
    private String announceBody;
    /** warm tips JSON array */
    private String warmTipsJson;
    /** NONE | UNPUBLISHED | PUBLISHED */
    private String publishStatus;
    private Date publishedAt;
    /** INTERNAL | EXTERNAL */
    private String visibility;
    /** DRAFT | ACTIVE | RESTORED | VOID */
    private String status;
    private String extraJson;
    private Integer accountCount;
    @Version
    private Integer version;
    @TableLogic
    private Boolean deleted;
}
