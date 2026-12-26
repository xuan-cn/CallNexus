package org.dromara.ai.workflow;

import org.dromara.ai.service.WaterRevenueQueryService;
import org.dromara.ai.workflow.AiWorkflowBusinessService.Descriptor;
import org.dromara.ai.workflow.AiWorkflowBusinessService.Result;
import org.dromara.ai.workflow.AiWorkflowBusinessService.Status;
import org.dromara.common.tenant.helper.TenantHelper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.math.BigDecimal;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Supplier;

@Configuration(proxyBeanMethods = false)
public class WaterRevenueBusinessServices {
    @Bean
    AiWorkflowBusinessService waterRevenueUserInfo(ObjectProvider<WaterRevenueQueryService> revenue) {
        return capability("query_revenue_user_info", "查询营收用户基础信息", revenue, (service, account) -> {
            var info = service.queryUserInfo(account);
            if (info == null || !info.ok()) return result(Status.TEMP_FAILURE);
            return success("已查询到该户基础信息。");
        });
    }

    @Bean
    AiWorkflowBusinessService waterRevenueBalance(ObjectProvider<WaterRevenueQueryService> revenue) {
        return capability("query_revenue_balance", "查询营收余额", revenue, Map.of("balance", "账户余额（元）"), (service, account) -> {
            var balance = service.queryBalance(account);
            if (balance == null || !balance.ok()) return result(Status.TEMP_FAILURE);
            if ("暂无账单数据".equals(balance.message())) return result(Status.NOT_FOUND);
            BigDecimal amount = decimal(balance.balance());
            if (amount == null) return result(Status.TEMP_FAILURE);
            return new Result(Status.SUCCESS, Map.of("summary", "营收系统显示该户当前余额" + amount.toPlainString() + "元。",
                "balance", amount.toPlainString()));
        });
    }

    @Bean
    AiWorkflowBusinessService waterRevenueBill(ObjectProvider<WaterRevenueQueryService> revenue) {
        return capability("query_revenue_bill", "查询欠费停水名单", revenue, (service, account) -> {
            var bill = service.queryBill(account);
            if (bill == null || !bill.ok()) return result(Status.TEMP_FAILURE);
            if ("暂无账单数据".equals(bill.message())) return result(Status.NOT_FOUND);
            BigDecimal amount = decimal(bill.arrearsTotal());
            if (amount == null || amount.signum() < 0) return result(Status.TEMP_FAILURE);
            if (amount.signum() == 0) return success("该户当前未在欠费停水名单。");
            return success("欠费停水名单显示该户欠费" + amount.toPlainString() + "元。");
        });
    }

    @Bean
    AiWorkflowBusinessService waterRevenuePay(ObjectProvider<WaterRevenueQueryService> revenue) {
        return capability("query_revenue_pay", "查询营收缴费记录", revenue, (service, account) -> {
            var pay = service.queryPay(account);
            if (pay == null || !pay.ok()) return result(Status.TEMP_FAILURE);
            if (pay.items() == null || pay.items().isEmpty()) return result(Status.NOT_FOUND);
            BigDecimal amount = decimal(pay.items().get(0).amount());
            if (amount == null) return result(Status.TEMP_FAILURE);
            return success("查询到" + pay.items().size() + "笔缴费记录，返回列表首笔金额为" + amount.toPlainString() + "元。");
        });
    }

    @Bean
    AiWorkflowBusinessService waterRevenueUsage(ObjectProvider<WaterRevenueQueryService> revenue) {
        return capability("query_revenue_usage", "查询营收用水信息", revenue, (service, account) -> {
            var usage = service.queryWaterUsage(account);
            if (usage == null || !usage.ok()) return result(Status.TEMP_FAILURE);
            if (usage.items() == null || usage.items().isEmpty()) return result(Status.NOT_FOUND);
            BigDecimal amount = decimal(usage.items().get(0).usage());
            if (amount == null || amount.signum() < 0) return result(Status.TEMP_FAILURE);
            return success("查询到" + usage.items().size() + "期用水记录，返回列表首期用水量为" + amount.toPlainString() + "吨。");
        });
    }

    private static AiWorkflowBusinessService capability(String code, String name,
        ObjectProvider<WaterRevenueQueryService> revenue,
        BiFunction<WaterRevenueQueryService, String, Result> operation) {
        return capability(code, name, revenue, Map.of(), operation);
    }

    private static AiWorkflowBusinessService capability(String code, String name,
        ObjectProvider<WaterRevenueQueryService> revenue, Map<String, String> optionalOutputs,
        BiFunction<WaterRevenueQueryService, String, Result> operation) {
        return new RevenueCapability(new Descriptor(code, name, Map.of("accountNo", "户号"), Map.of("summary", "允许播报的查询摘要"), optionalOutputs),
            revenue::getIfAvailable, operation);
    }

    record RevenueCapability(Descriptor descriptor,
                             Supplier<WaterRevenueQueryService> revenue,
                             BiFunction<WaterRevenueQueryService, String, Result> operation)
        implements AiWorkflowBusinessService {
        @Override
        public Result query(Map<String, String> inputs) {
            String account = inputs.getOrDefault("accountNo", "").strip();
            if (!account.matches("[0-9]{1,64}")) return result(Status.NEEDS_INPUT);
            String tenant = TenantHelper.getTenantId();
            if (tenant == null || tenant.isBlank()) return result(Status.TEMP_FAILURE);
            var service = revenue.get();
            return service == null ? result(Status.TEMP_FAILURE) : operation.apply(service, account);
        }
    }

    private static BigDecimal decimal(String value) {
        if (value == null || !value.strip().matches("[+-]?[0-9]{1,18}(\\.[0-9]{1,6})?")) return null;
        return new BigDecimal(value.strip()).stripTrailingZeros();
    }

    private static Result result(Status status) {
        return new Result(status);
    }

    private static Result success(String summary) {
        return new Result(Status.SUCCESS, Map.of("summary", summary));
    }
}
