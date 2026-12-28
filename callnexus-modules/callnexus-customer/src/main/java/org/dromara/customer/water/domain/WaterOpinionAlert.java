package org.dromara.customer.water.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.tenant.core.TenantEntity;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("cc_water_opinion_alert")
public class WaterOpinionAlert extends TenantEntity {
    @TableId
    private Long id;
    private Long ruleId;
    private String ruleName;
    private String metricCode;
    private String windowType;
    private LocalDateTime windowStart;
    private LocalDateTime windowEnd;
    private String dimKey;
    private String district;
    private String bizCategory;
    private String bizTopic;
    private BigDecimal currentValue;
    private BigDecimal baselineValue;
    private BigDecimal changeRate;
    private String alertLevel;
    private String status;
    private Integer ticketCount;
    private String ticketIds;
    private String ticketNos;
    private String summary;
    private LocalDateTime triggeredAt;
    private Long acknowledgedBy;
    private String acknowledgedName;
    private LocalDateTime acknowledgedAt;
    private String transferredTo;
    private LocalDateTime transferredAt;
    private Long closedBy;
    private String closedName;
    private LocalDateTime closedAt;
    private String handleRemark;
    @Version
    private Integer version;
    @TableLogic
    private Boolean deleted;
}
