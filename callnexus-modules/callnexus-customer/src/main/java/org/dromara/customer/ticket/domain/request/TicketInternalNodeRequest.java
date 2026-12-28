package org.dromara.customer.ticket.domain.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class TicketInternalNodeRequest {
    /** SIGN | ACCEPT | DISPATCH | ARRIVE | PROCESS | COMPLETE | REPORT | CLOSE | FOLLOW */
    @NotBlank
    private String action;
    /** remark / process note / follow content */
    private String content;
    /** DISPATCH: assigned operator user id（多人时取第一人） */
    private Long handlerUserId;
    /** DISPATCH: assigned operator display name (责任人，可多人逗号分隔) */
    private String handlerUserName;
    /** DISPATCH: 责任人联系电话 */
    private String responsiblePhone;
    /** DISPATCH: 预计进场时间 */
    private String expectedArrivalAt;
    /** ARRIVE: 实际进场时间 */
    private String arrivalAt;
    /** ARRIVE: 进场情况 */
    private String arrivalNote;
    /** ARRIVE: 进场附件 OSS ID，逗号分隔 */
    private String arrivalAttachments;
    /** true=无需进场（营销等场景） */
    private Boolean skipArrival;
    /** REPORT: 事件原因 */
    private String eventCause;
    /** REPORT / PROCESS: 处理措施 */
    private String handleMeasure;
    /** PROCESS / REPORT: 处理结果 */
    private String handleResult;
    /** PROCESS: 处理中工作照片 OSS ID，逗号分隔 */
    private String handleAttachments;
    /** COMPLETE: 处理完毕说明 */
    private String completeNote;
    /** COMPLETE: 完成照片 OSS ID，逗号分隔 */
    private String completeAttachments;
    /** REPORT: 本次工单处理总结 */
    private String reportSummary;
    /** FOLLOW: 跟进附件 OSS ID，逗号分隔 */
    private String followAttachments;

    /** CLOSE: 工时（小时） */
    private BigDecimal workHours;
    /** CLOSE: 未评价 | 满意 | 一般 | 不满意 */
    private String satisfaction;
    /** CLOSE: 我方 | 用户方 */
    private String responsibility;
    private String userOpinion;
    /** CLOSE: 及时 | 未及时 | 无需进场 */
    private String arrivalOnTime;
    /** CLOSE: 未超时 | 超时 */
    private String overtime;
    /** CLOSE: 合格 | 不合格 */
    private String qualified;
    /** CLOSE: 是 | 否 */
    private String resent;
    /** CLOSE: 是 | 否 */
    private String terminated;
    /** CLOSE: 是 | 否 */
    private String urged;
    /** CLOSE: 没有误判 | 有误判 */
    private String misjudged;
    private String remark;
}
