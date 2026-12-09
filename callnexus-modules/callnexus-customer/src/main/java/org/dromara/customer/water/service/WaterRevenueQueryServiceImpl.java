package org.dromara.customer.water.service;

import lombok.RequiredArgsConstructor;
import org.dromara.ai.service.WaterRevenueQueryService;
import org.dromara.ai.service.model.WaterBillResult;
import org.dromara.ai.service.model.WaterPayResult;
import org.dromara.ai.service.model.WaterPaymentItem;
import org.dromara.ai.service.model.WaterUsageItem;
import org.dromara.ai.service.model.WaterUsageResult;
import org.dromara.ai.service.model.WaterUserInfoResult;
import org.dromara.customer.water.domain.dto.WaterDtos;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 营收四接口封装：customer 侧对接结果适配为 AI 查询 DTO。
 */
@Service
@RequiredArgsConstructor
public class WaterRevenueQueryServiceImpl implements WaterRevenueQueryService {
    private final WaterIntegrationService waterIntegrationService;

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
    public WaterBillResult queryBill(String accountNo) {
        String no = trim(accountNo);
        if (!StringUtils.hasText(no)) {
            return new WaterBillResult(false, null, null, null, null, null, null,
                "请提供户号后再查询欠费。", "缺少户号", List.of());
        }
        try {
            WaterDtos.BillingResult bill = waterIntegrationService.billing(no, "CALLCENTER", null);
            List<Map<String, Object>> rows = new ArrayList<>();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("accountNo", bill.getAccountNo());
            row.put("accountName", bill.getAccountName());
            row.put("balance", bill.getBalance());
            row.put("arrearsTotal", bill.getArrearsTotal());
            row.put("arrearsPeriods", bill.getArrearsPeriods());
            row.put("billingPeriod", bill.getBillingPeriod());
            rows.add(row);

            double arrears = parseAmount(bill.getArrearsTotal());
            String summary;
            if (arrears > 0) {
                summary = "户号" + blankTo(bill.getAccountNo(), no) + "当前欠费"
                    + formatAmount(bill.getArrearsTotal()) + "元"
                    + (bill.getArrearsPeriods() != null && bill.getArrearsPeriods() > 0
                    ? "，共" + bill.getArrearsPeriods() + "期" : "")
                    + (StringUtils.hasText(bill.getBalance()) ? "，账户余额" + formatAmount(bill.getBalance()) + "元" : "")
                    + "。";
            } else {
                summary = "户号" + blankTo(bill.getAccountNo(), no) + "当前无欠费"
                    + (StringUtils.hasText(bill.getBalance()) ? "，账户余额" + formatAmount(bill.getBalance()) + "元" : "")
                    + "。";
            }
            boolean ok = "成功".equals(bill.getResponseCode()) || "暂无账单数据".equals(bill.getResponseCode());
            return new WaterBillResult(
                ok,
                bill.getAccountNo(),
                bill.getAccountName(),
                bill.getBalance(),
                bill.getArrearsTotal(),
                bill.getArrearsPeriods(),
                bill.getBillingPeriod(),
                summary,
                bill.getResponseCode(),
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

    private static double parseAmount(String value) {
        if (!StringUtils.hasText(value)) {
            return 0;
        }
        try {
            return Double.parseDouble(value.trim().replaceAll("\\s+", ""));
        } catch (Exception e) {
            return 0;
        }
    }
}
