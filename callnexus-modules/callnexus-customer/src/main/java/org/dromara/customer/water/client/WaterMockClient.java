package org.dromara.customer.water.client;

import org.dromara.customer.water.domain.dto.WaterDtos;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
public class WaterMockClient {
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static final Map<String, String> PHONE_ACCOUNT = Map.of(
        "13909710001", "0101028831",
        "13909712206", "0100882106",
        "097188886666", "0102037742"
    );

    private static final Map<String, WaterDtos.AccountProfile> PROFILES = buildProfiles();

    public WaterDtos.AccountByPhoneResult accountByPhone(String phone) {
        WaterDtos.AccountByPhoneResult result = new WaterDtos.AccountByPhoneResult();
        result.setPhone(phone);
        result.setAccountNo(PHONE_ACCOUNT.get(normalizePhone(phone)));
        if (result.getAccountNo() != null && !result.getAccountNo().isBlank()) {
            result.getAccountNos().add(result.getAccountNo());
        }
        return result;
    }

    public WaterDtos.AccountProfile accountProfile(String accountNo) {
        WaterDtos.AccountProfile profile = PROFILES.get(accountNo);
        if (profile != null) {
            return profile;
        }
        WaterDtos.AccountProfile fallback = new WaterDtos.AccountProfile();
        fallback.setAccountNo(accountNo);
        fallback.setAccountName("未知用户");
        fallback.setAddress("西宁市");
        fallback.setRegion("其他");
        fallback.setReservedPhone("");
        return fallback;
    }

    public WaterDtos.BillingResult billing(String accountNo) {
        WaterDtos.BillingResult result = new WaterDtos.BillingResult();
        result.setAccountNo(accountNo);
        WaterDtos.AccountProfile profile = accountProfile(accountNo);
        result.setAccountName(profile.getAccountName());
        result.setAddress(profile.getAddress());
        result.setBusinessOffice("城东营业厅");
        result.setAccountStatus("正常");
        result.setBalance("36.50");
        result.setCurrentAmountDue("28.00");
        result.setBillingPeriod("2026-10");
        result.setPaymentDueDate("2026-11-25");
        result.setArrearsPeriods(0);
        result.setArrearsTotal("0.00");
        WaterDtos.PaymentItem pay = new WaterDtos.PaymentItem();
        pay.setPeriod("2026-09");
        pay.setAmount("27.40");
        pay.setPaidAt("2026-10-08");
        pay.setStatus("已缴");
        pay.setPayMode("营业厅");
        pay.setBalanceAfter("36.50");
        result.getRecentPayments().add(pay);
        result.setResponseCode("成功");
        return result;
    }

    public WaterDtos.PayResult pay(String accountNo) {
        WaterDtos.PayResult result = new WaterDtos.PayResult();
        result.setAccountNo(accountNo);
        result.setResponseCode("成功");
        WaterDtos.PaymentItem pay = new WaterDtos.PaymentItem();
        pay.setPeriod("2026-09");
        pay.setAmount("27.40");
        pay.setPaidAt("2026-10-08 10:20:00");
        pay.setStatus("预收");
        pay.setPayMode("水务机构坐收");
        pay.setBalanceAfter("36.50");
        result.getItems().add(pay);
        result.setMessage("共 1 条");
        return result;
    }

    public WaterDtos.WaterUsageResult waterBill(String accountNo) {
        WaterDtos.WaterUsageResult result = new WaterDtos.WaterUsageResult();
        result.setAccountNo(accountNo);
        result.setResponseCode("成功");
        WaterDtos.WaterUsageItem item = new WaterDtos.WaterUsageItem();
        item.setPeriod("2026-10");
        item.setLastRead("948");
        item.setThisRead("967");
        item.setUsage("19");
        item.setAmountDue("57.00");
        item.setSettleStatus("全部结清");
        item.setAccountName(accountProfile(accountNo).getAccountName());
        result.getItems().add(item);
        result.setMessage("共 1 期");
        return result;
    }

    public WaterDtos.OutageResult outage(String accountNo) {
        WaterDtos.OutageResult result = new WaterDtos.OutageResult();
        result.setAccountNo(accountNo);
        if ("0101028831".equals(accountNo) || "0100882106".equals(accountNo)) {
            result.setHasOutage(true);
            result.setOutageType("计划性");
            result.setReason("管网检修");
            result.setStartTime(LocalDateTime.now().withHour(8).withMinute(0).withSecond(0).format(TS));
            result.setExpectedRestoreTime(LocalDateTime.now().withHour(18).withMinute(0).withSecond(0).format(TS));
            result.setImpactScope(accountProfile(accountNo).getRegion() + "部分片区");
            result.setEmergencyWaterPoints("就近供水点请咨询热线");
            result.setSourceUnit("管网管理部");
        } else {
            result.setHasOutage(false);
        }
        return result;
    }

    public List<WaterDtos.DepartmentNode> departments() {
        List<WaterDtos.DepartmentNode> list = new ArrayList<>();
        list.add(node("D100", "营销管理部", null));
        list.add(node("D200", "生产管理部", null));
        list.add(node("D220", "管网管理部", null));
        list.add(node("D300", "水质检测中心", null));
        list.add(node("D400", "二次供水管理部", null));
        list.add(node("D500", "客服中心", null));
        return list;
    }

    /** 模拟客户侧：平台传业务参数，回推荐转办部门 */
    public WaterDtos.DepartmentSuggestResult suggestDepartment(WaterDtos.DepartmentSuggestRequest request) {
        String topic = safe(request == null ? null : request.getBizTopic());
        String category = safe(request == null ? null : request.getBizCategory());
        String text = String.join(" ",
            topic,
            category,
            safe(request == null ? null : request.getIssueDescription()),
            safe(request == null ? null : request.getSummary()),
            safe(request == null ? null : request.getAddress())
        );
        WaterDtos.DepartmentSuggestResult result = new WaterDtos.DepartmentSuggestResult();
        if (topic.contains("无水") || topic.contains("水压") || text.matches("(?s).*(无水|水压\\s*小).*")) {
            fillSuggest(result, "D200", "生产管理部", "客户规则：无水/水压类派生产管理部");
        } else if (text.matches("(?s).*(水质|发黄|泥沙|异味|浑浊).*") || topic.contains("水质")) {
            fillSuggest(result, "D300", "水质检测中心", "客户规则：水质异常派水质检测中心");
        } else if (text.matches("(?s).*(抄表|水量|水费|欠费).*") || topic.contains("抄表") || topic.contains("缴费")) {
            fillSuggest(result, "D100", "营销管理部", "客户规则：抄表收费类派营销管理部");
        } else if (text.matches("(?s).*(二次供水|加压).*")) {
            fillSuggest(result, "D400", "二次供水管理部", "客户规则：二次加压相关派二次供水管理部");
        } else if (text.matches("(?s).*(冒水|漏水|管道|井盖|表井|管网|路面恢复).*")
            || category.contains("报修")
            || topic.contains("管道") || topic.contains("井")) {
            fillSuggest(result, "D220", "管网管理部", "客户规则：管网/报修类派管网管理部");
        } else if (category.contains("投诉") || topic.contains("服务态度")) {
            fillSuggest(result, "D500", "客服中心", "客户规则：服务投诉默认客服中心");
        } else {
            fillSuggest(result, "D220", "管网管理部", "客户规则：未命中专项时默认管网管理部，坐席可改");
        }
        return result;
    }

    private void fillSuggest(WaterDtos.DepartmentSuggestResult result, String code, String name, String reason) {
        result.setDeptCode(code);
        result.setDeptName(name);
        result.setReason(reason);
    }

    private String safe(String value) {
        return value == null ? "" : value.trim();
    }

    public WaterDtos.TicketPushResult ticketPush(WaterDtos.TicketPushRequest request) {
        WaterDtos.TicketPushResult result = new WaterDtos.TicketPushResult();
        result.setAccepted(true);
        result.setExternalTicketNo("W2-" + request.getTicketNo());
        result.setMessage("Mock 已受理");
        return result;
    }

    public WaterDtos.TicketSecondaryOpResult ticketSecondaryOp(WaterDtos.TicketSecondaryOpRequest request) {
        WaterDtos.TicketSecondaryOpResult result = new WaterDtos.TicketSecondaryOpResult();
        result.setAccepted(true);
        String type = request.getOpType() == null ? "OP" : request.getOpType();
        result.setExternalOpNo("W2-" + type + "-" + System.currentTimeMillis() % 100000);
        result.setMessage("Mock 已接收二次操作：" + type);
        return result;
    }

    public WaterDtos.DispatchStatusView ticketStatus(String ticketNo, String externalTicketNo) {
        WaterDtos.DispatchStatusView view = new WaterDtos.DispatchStatusView();
        view.setTicketNo(ticketNo);
        view.setExternalTicketNo(externalTicketNo != null && !externalTicketNo.isBlank()
            ? externalTicketNo : "W2-" + ticketNo);
        view.setStatus("待签收");
        view.setUpdatedAt(LocalDateTime.now().format(TS));
        return view;
    }

    public WaterDtos.DispatchStatusView advance(WaterDtos.DispatchStatusView current) {
        Map<String, String> next = new LinkedHashMap<>();
        next.put("待签收", "已签收");
        next.put("已签收", "派工");
        next.put("派工", "进场");
        next.put("进场", "处理中");
        next.put("处理中", "上报");
        next.put("上报", "办结");
        String status = current.getStatus() == null ? "待签收" : current.getStatus();
        String now = LocalDateTime.now().format(TS);
        String to = next.getOrDefault(status, status);
        current.setStatus(to);
        current.setUpdatedAt(now);
        switch (to) {
            case "已签收" -> {
                current.setSignDept(current.getSignDept() != null ? current.getSignDept() : "管网管理部");
                current.setSignPerson("赵敏");
                current.setSignTime(now);
            }
            case "派工" -> {
                current.setAssignTime(now);
                current.setResponsiblePerson("马师傅");
                current.setResponsiblePhone("13997110086");
                current.setExpectedArrivalTime(now);
                current.setExpectedArrivalNote("按派工时间进场");
            }
            case "进场" -> {
                current.setActualArrivalTime(now);
                current.setActualArrivalSystemTime(now);
                current.setArrivalOnTime("及时");
            }
            case "处理中" -> {
                current.setEventCause("现场排查");
                current.setHandleMeasure("现场处置");
                current.setHandleResult("处理中");
            }
            case "上报" -> {
                current.setReportTime(now);
                current.setReporter("赵敏");
                current.setOvertime("未超时");
                current.setQualified("合格");
                current.setMisjudged("没有误判");
                current.setResent("否");
                current.setTerminated("否");
                current.setUrged("否");
                current.setHandleResult("现场已处置完毕，供水恢复正常");
                // 二级办理回传的现场照片（逗号分隔 URL；正式对接同字段）
                current.setAttachments(
                    "https://picsum.photos/seed/xining-water-before/640/480,"
                        + "https://picsum.photos/seed/xining-water-after/640/480"
                );
            }
            case "办结" -> {
                current.setCloseTime(now);
                current.setCloser("李娜");
                current.setWorkHours(new java.math.BigDecimal("2.5"));
                current.setSatisfaction("未评价");
                current.setResponsibility("我方");
                if (current.getAttachments() == null || current.getAttachments().isBlank()) {
                    current.setAttachments(
                        "https://picsum.photos/seed/xining-water-before/640/480,"
                            + "https://picsum.photos/seed/xining-water-after/640/480"
                    );
                }
                if (current.getHandleResult() == null || current.getHandleResult().isBlank()) {
                    current.setHandleResult("现场已处置完毕，供水恢复正常");
                }
            }
            default -> {
            }
        }
        return current;
    }

    private static WaterDtos.DepartmentNode node(String code, String name, String parent) {
        WaterDtos.DepartmentNode n = new WaterDtos.DepartmentNode();
        n.setDeptCode(code);
        n.setDeptName(name);
        n.setParentDeptCode(parent);
        return n;
    }

    private static String normalizePhone(String phone) {
        return phone == null ? "" : phone.replaceAll("[\\s-]", "");
    }

    private static Map<String, WaterDtos.AccountProfile> buildProfiles() {
        Map<String, WaterDtos.AccountProfile> map = new LinkedHashMap<>();
        map.put("0101028831", profile("0101028831", "马秀兰", "城东区五四大街12号3单元502", "城东区", "13909710001"));
        map.put("0102037742", profile("0102037742", "青海商贸有限公司", "城中区建国路88号", "城中区", "0971-88886666"));
        map.put("0100882106", profile("0100882106", "张海燕", "城东区大众街8号韵家口小区6号楼3单元12层", "城东区", "13909712206"));
        return map;
    }

    private static WaterDtos.AccountProfile profile(String no, String name, String address, String region, String phone) {
        WaterDtos.AccountProfile p = new WaterDtos.AccountProfile();
        p.setAccountNo(no);
        p.setAccountName(name);
        p.setAddress(address);
        p.setRegion(region);
        p.setReservedPhone(phone);
        return p;
    }
}
