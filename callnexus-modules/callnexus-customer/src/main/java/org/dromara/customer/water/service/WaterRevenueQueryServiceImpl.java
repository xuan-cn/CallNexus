package org.dromara.customer.water.service;

import lombok.RequiredArgsConstructor;
import org.dromara.ai.service.WaterRevenueQueryService;
import org.dromara.ai.service.model.WaterBalanceResult;
import org.dromara.ai.service.model.WaterBillResult;
import org.dromara.ai.service.model.WaterPayResult;
import org.dromara.ai.service.model.WaterPaymentItem;
import org.dromara.ai.service.model.WaterUsageItem;
import org.dromara.ai.service.model.WaterUsageResult;
import org.dromara.ai.service.model.WaterUserInfoResult;
import org.dromara.customer.water.domain.dto.WaterArrearsOutageDtos;
import org.dromara.customer.water.domain.dto.WaterDtos;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 营收 / 本地名单查询封装：对接结果适配为 AI 查询 DTO。
 * {@code queryBalance} 只打营收 /bill；{@code queryBill} 只查本地欠费停水导入名单。
 */
@Service
@RequiredArgsConstructor
public class WaterRevenueQueryServiceImpl implements WaterRevenueQueryService {
    private final WaterIntegrationService waterIntegrationService;
    private final WaterArrearsOutageService waterArrearsOutageService;

    @Override
    public WaterUserInfoResult queryUserInfo(String accountNo) {
        String no = trim(accountNo);
        if (!StringUtils.hasText(no)) {
            return new WaterUserInfoResult(false, null, null, null, null, null, null,
                "请提供户号后再查询用户信息。", "缺少户号");
        }
        try {
            WaterDtos.AccountProfile profile = waterIntegrationService.accountProfile(no, null);
            String name = blankTo(profile.getAccountName(), "客户");
            String summary = "户号" + blankTo(profile.getAccountNo(), no) + "，户名" + name
                + (StringUtils.hasText(profile.getAddress()) ? "，地址" + profile.getAddress() : "")
                + (StringUtils.hasText(profile.getReservedPhone()) ? "，预留电话" + profile.getReservedPhone() : "")
                + "。";
            return new WaterUserInfoResult(
                true,
                profile.getAccountNo(),
                profile.getAccountName(),
                profile.getAddress(),
                profile.getRegion(),
                profile.getReservedPhone(),
                null,
                summary,
                "成功"
            );
        } catch (Exception e) {
            return new WaterUserInfoResult(false, no, null, null, null, null, null,
                "暂时查不到该户基础信息，请稍后再试或转人工。", e.getMessage());
        }
    }

    @Override
    public WaterBalanceResult queryBalance(String accountNo) {
        String no = trim(accountNo);
        if (!StringUtils.hasText(no)) {
            return new WaterBalanceResult(false, null, null, null, null, null, null,
                "请提供户号后再查询余额。", "缺少户号");
        }
        try {
            // 营收 GET /bill：只取用户余额 PREPAY_AMT
            WaterDtos.BillingResult billing = waterIntegrationService.billing(no, "AI", null);
            String balance = trim(billing.getBalance());
            boolean noBill = "暂无账单数据".equals(billing.getResponseCode());
            boolean empty = noBill && !StringUtils.hasText(balance);
            boolean ok = "成功".equals(billing.getResponseCode()) || noBill;
            if (!ok || (!empty && !StringUtils.hasText(balance))) {
                return new WaterBalanceResult(false, no, null, null, null, null, null,
                    "暂时查不到余额信息，请稍后再试或转人工。",
                    ok ? "营收未返回余额" : billing.getResponseCode());
            }
            String summary;
            if (empty) {
                summary = "户号" + blankTo(billing.getAccountNo(), no) + "暂无账单数据。";
            } else {
                StringBuilder sb = new StringBuilder();
                sb.append("户号").append(blankTo(billing.getAccountNo(), no));
                if (StringUtils.hasText(billing.getAccountName())) {
                    sb.append("，户名").append(billing.getAccountName().trim());
                }
                sb.append("，当前余额").append(formatAmount(balance)).append("元。");
                summary = sb.toString();
            }
            return new WaterBalanceResult(
                ok,
                billing.getAccountNo(),
                billing.getAccountName(),
                billing.getAddress(),
                empty ? null : balance,
                null,
                billing.getBillingPeriod(),
                summary,
                empty ? billing.getResponseCode() : "成功"
            );
        } catch (Exception e) {
            return new WaterBalanceResult(false, no, null, null, null, null, null,
                "暂时查不到余额信息，请稍后再试或转人工。", e.getMessage());
        }
    }

    @Override
    public WaterBillResult queryBill(String accountNo) {
        String no = trim(accountNo);
        if (!StringUtils.hasText(no)) {
            return new WaterBillResult(false, null, null, null, null, null, null,
                "请提供户号后再查询欠费。", "缺少户号", List.of());
        }
        try {
            // 本地欠费停水导入名单（ACTIVE），不调营收 /bill
            WaterArrearsOutageDtos.View row = waterArrearsOutageService.findActiveView(no);
            if (row == null) {
                return new WaterBillResult(
                    true,
                    no,
                    null,
                    null,
                    "0",
                    0,
                    null,
                    "户号" + no + "当前未在欠费停水名单。",
                    "暂无账单数据",
                    List.of()
                );
            }
            String amount = row.getArrearsAmount() == null ? "0" : row.getArrearsAmount().toPlainString();
            List<Map<String, Object>> rows = new ArrayList<>();
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("accountNo", row.getAccountNo());
            item.put("accountName", row.getAccountName());
            item.put("meterNo", row.getMeterNo());
            item.put("arrearsTotal", amount);
            item.put("arrearsMonths", row.getArrearsMonths());
            item.put("arrearsPeriod", row.getArrearsPeriod());
            item.put("address", row.getAddress());
            item.put("phone", row.getPhone());
            item.put("status", row.getStatus());
            rows.add(item);

            StringBuilder sb = new StringBuilder();
            sb.append("户号").append(blankTo(row.getAccountNo(), no)).append("当前因欠费停水");
            if (StringUtils.hasText(row.getAccountName())) {
                sb.append("，户名").append(row.getAccountName().trim());
            }
            sb.append("，欠费合计").append(formatAmount(amount)).append("元");
            if (row.getArrearsMonths() != null && row.getArrearsMonths() > 0) {
                sb.append("，欠费").append(row.getArrearsMonths()).append("个月");
            }
            if (StringUtils.hasText(row.getArrearsPeriod())) {
                sb.append("，周期").append(row.getArrearsPeriod().trim());
            }
            sb.append("。");
            return new WaterBillResult(
                true,
                row.getAccountNo(),
                row.getAccountName(),
                null,
                amount,
                row.getArrearsMonths(),
                row.getArrearsPeriod(),
                sb.toString(),
                "成功",
                rows
            );
        } catch (Exception e) {
            return new WaterBillResult(false, no, null, null, null, null, null,
                "暂时查不到欠费信息，请稍后再试或转人工。", e.getMessage(), List.of());
        }
    }

    @Override
    public WaterPayResult queryPay(String accountNo) {
        String no = trim(accountNo);
        if (!StringUtils.hasText(no)) {
            return new WaterPayResult(false, null, "请提供户号后再查询缴费记录。", "缺少户号", List.of());
        }
        try {
            WaterDtos.PayResult pay = waterIntegrationService.pay(no, null);
            List<WaterPaymentItem> items = new ArrayList<>();
            if (pay.getItems() != null) {
                for (WaterDtos.PaymentItem item : pay.getItems()) {
                    items.add(new WaterPaymentItem(
                        item.getPaidAt(),
                        item.getAmount(),
                        item.getStatus(),
                        item.getPayMode(),
                        item.getBalanceAfter()
                    ));
                }
            }
            String summary;
            if (items.isEmpty()) {
                summary = "户号" + blankTo(pay.getAccountNo(), no) + "暂无缴费记录。";
            } else {
                WaterPaymentItem latest = items.get(0);
                summary = "户号" + blankTo(pay.getAccountNo(), no) + "最近一笔缴费"
                    + formatAmount(latest.amount()) + "元"
                    + (StringUtils.hasText(latest.paidAt()) ? "，时间" + latest.paidAt() : "")
                    + (items.size() > 1 ? "；共查到" + items.size() + "条记录" : "")
                    + "。";
            }
            return new WaterPayResult(
                "成功".equals(pay.getResponseCode()),
                pay.getAccountNo(),
                summary,
                pay.getMessage(),
                items
            );
        } catch (Exception e) {
            return new WaterPayResult(false, no, "暂时查不到缴费记录，请稍后再试或转人工。", e.getMessage(), List.of());
        }
    }

    @Override
    public WaterUsageResult queryWaterUsage(String accountNo) {
        String no = trim(accountNo);
        if (!StringUtils.hasText(no)) {
            return new WaterUsageResult(false, null, "请提供户号后再查询用水信息。", "缺少户号", List.of());
        }
        try {
            WaterDtos.WaterUsageResult usage = waterIntegrationService.waterBill(no, null);
            List<WaterUsageItem> items = new ArrayList<>();
            if (usage.getItems() != null) {
                for (WaterDtos.WaterUsageItem item : usage.getItems()) {
                    items.add(new WaterUsageItem(
                        item.getPeriod(),
                        item.getLastRead(),
                        item.getThisRead(),
                        item.getUsage(),
                        item.getAmountDue(),
                        item.getSettleStatus()
                    ));
                }
            }
            String summary;
            if (items.isEmpty()) {
                summary = "户号" + blankTo(usage.getAccountNo(), no) + "暂无用水记录。";
            } else {
                WaterUsageItem latest = items.get(0);
                summary = "户号" + blankTo(usage.getAccountNo(), no)
                    + (StringUtils.hasText(latest.period()) ? "在" + latest.period() + "账期" : "")
                    + "用水量" + blankTo(latest.usage(), "未知") + "吨"
                    + (StringUtils.hasText(latest.amountDue()) ? "，应收" + formatAmount(latest.amountDue()) + "元" : "")
                    + (StringUtils.hasText(latest.settleStatus()) ? "，" + latest.settleStatus() : "")
                    + "。";
            }
            return new WaterUsageResult(
                "成功".equals(usage.getResponseCode()),
                usage.getAccountNo(),
                summary,
                usage.getMessage(),
                items
            );
        } catch (Exception e) {
            return new WaterUsageResult(false, no, "暂时查不到用水信息，请稍后再试或转人工。", e.getMessage(), List.of());
        }
    }

    private static String trim(String value) {
        return value == null ? null : value.trim();
    }

    private static String blankTo(String value, String fallback) {
        return StringUtils.hasText(value) ? value.trim() : fallback;
    }

    private static String formatAmount(String value) {
        if (!StringUtils.hasText(value)) {
            return "0";
        }
        String trimmed = value.trim().replaceAll("\\s+", "");
        try {
            double n = Double.parseDouble(trimmed);
            if (Math.abs(n - Math.rint(n)) < 0.001) {
                return String.valueOf((long) Math.rint(n));
            }
            return String.format("%.2f", n);
        } catch (Exception e) {
            return trimmed;
        }
    }

}
