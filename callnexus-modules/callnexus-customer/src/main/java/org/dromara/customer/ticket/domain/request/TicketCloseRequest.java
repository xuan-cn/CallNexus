package org.dromara.customer.ticket.domain.request;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 办结表单（对齐客户二级工单办结字段，本地落库）。
 */
@Data
public class TicketCloseRequest {
    /** 工时（小时） */
    private BigDecimal workHours;
    /** 未评价 | 满意 | 不满意 */
    private String satisfaction;
    /** 我方 | 用户方 */
    private String responsibility;
    private String userOpinion;
    /** 及时 | 未及时 */
    private String arrivalOnTime;
    /** 未超时 | 超时 */
    private String overtime;
    /** 合格 | 不合格 */
    private String qualified;
    /** 是 | 否 */
    private String resent;
    /** 是 | 否 */
    private String terminated;
    /** 没有误判 | 有误判 */
    private String misjudged;
    private String remark;
}
