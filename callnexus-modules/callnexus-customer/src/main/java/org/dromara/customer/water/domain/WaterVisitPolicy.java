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
    /** 分流判定使用的 AI 机器人（取其聊天模型） */
    private Long aiAgentId;
    /** [{id,text,createdBy,createdByName,createdAt}] */
    private String conditionsJson;
    /** 兼容旧字段 REPORT | RESOLVED */
    private String triggerStage;
    /** 二级触发分流节点，如：上报 / 办结 */
    private String triggerStatus;
    /** 兼容旧单字段，如 handleResult */
    private String judgeField;
    /** 分流判定主依据字段 JSON 数组，如 ["handleResult","handleMeasure"] */
    private String judgeFieldsJson;
    /** 咨询/简易默认是否回访 */
    private Boolean simpleDefaultCallback;
    /** 正式单是否要求回访后再关闭 */
    private Boolean requireVisitBeforeClose;
    /** 可走智能体回访的正式单紧急程度编码 JSON，如 ["URGENT","CRITICAL"] */
    private String formalUrgencyCodesJson;
    /** 来电业务受理默认工单模板（租户统一，弹屏不再逐次选择） */
    private Long intakeTemplateId;
    /** 简易自动回访纠偏：仅自动办结近 N 天创建的未办结单 */
    private Integer simpleReconcileDays;
    @Version
    private Integer version;
    @TableLogic
    private Boolean deleted;
}
