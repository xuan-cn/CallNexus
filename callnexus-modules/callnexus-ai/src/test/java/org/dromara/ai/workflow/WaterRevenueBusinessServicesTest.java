package org.dromara.ai.workflow;

import org.dromara.ai.service.WaterRevenueQueryService;
import org.dromara.ai.service.model.WaterBalanceResult;
import org.dromara.ai.service.model.WaterBillResult;
import org.dromara.ai.workflow.AiWorkflowBusinessService.Status;
import org.dromara.ai.workflow.handler.ConditionNodeHandler;
import org.dromara.common.tenant.helper.TenantHelper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@Tag("dev")
class WaterRevenueBusinessServicesTest {
    private final WaterRevenueQueryService revenue = mock(WaterRevenueQueryService.class);
    private final StaticListableBeanFactory beans = new StaticListableBeanFactory(Map.of("revenue", revenue));

    @Test
    void rejectsInvalidAccountAndMissingTenantWithoutCallingRevenue() {
        try (var tenant = mockStatic(TenantHelper.class)) {
            var capability = bill();
            assertThat(capability.query(Map.of("accountNo", "not-a-number")).status()).isEqualTo(Status.NEEDS_INPUT);
            assertThat(capability.query(Map.of("accountNo", "0012")).status()).isEqualTo(Status.TEMP_FAILURE);
            verifyNoInteractions(revenue);
        }
    }

    @Test
    void queriesLocalArrearsOutageList() {
        try (var tenant = mockStatic(TenantHelper.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn("t1");
            var capability = bill();
            when(revenue.queryBill("0012")).thenReturn(
                billResult("12.50", "成功"),
                billResult(null, "暂无账单数据"),
                billResult(null, "成功")
            );
            assertThat(capability.query(Map.of("accountNo", "0012")).outputs())
                .containsExactlyEntriesOf(Map.of("summary", "欠费停水名单显示该户欠费12.5元。"));
            assertThat(capability.query(Map.of("accountNo", "0012")).status()).isEqualTo(Status.NOT_FOUND);
            assertThat(capability.query(Map.of("accountNo", "0012")).status()).isEqualTo(Status.TEMP_FAILURE);
            verify(revenue, times(3)).queryBill("0012");
        }
    }

    @Test
    void zeroBalanceMatchesTextEqualityWithoutTreatingMissingDataAsZero() throws Exception {
        var condition = new com.fasterxml.jackson.databind.ObjectMapper().readTree("""
            {"config":{"variable":"balance","operator":"EQ","compareValue":"0"}}
            """);
        try (var tenant = mockStatic(TenantHelper.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn("t1");
            when(revenue.queryBalance("0012")).thenReturn(balanceResult("0.00", "成功"),
                balanceResult("0.01", "成功"), balanceResult(null, "暂无账单数据"));
            var capability = balance();
            for (String expected : List.of("TRUE", "FALSE", "FALSE")) {
                var result = capability.query(Map.of("accountNo", "0012"));
                var context = new AiWorkflowNodeContext(condition, Map.copyOf(result.outputs()), null, 1L);
                assertThat(new ConditionNodeHandler().execute(context).branchValue()).isEqualTo(expected);
            }
        }
    }

    @Test
    void queriesBalanceFromRevenueBillApi() {
        try (var tenant = mockStatic(TenantHelper.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn("t1");
            var capability = balance();
            when(revenue.queryBalance("0012")).thenReturn(
                balanceResult("82.00", "成功"),
                balanceResult(null, "暂无账单数据"),
                new WaterBalanceResult(false, "0012", null, null, null, null, null, "fail", "error")
            );
            assertThat(capability.query(Map.of("accountNo", "0012")).outputs())
                .containsExactlyEntriesOf(Map.of("summary", "营收系统显示该户当前余额82元。", "balance", "82"));
            assertThat(capability.query(Map.of("accountNo", "0012")).status()).isEqualTo(Status.NOT_FOUND);
            assertThat(capability.query(Map.of("accountNo", "0012")).status()).isEqualTo(Status.TEMP_FAILURE);
            verify(revenue, times(3)).queryBalance("0012");
        }
    }

    private AiWorkflowBusinessService bill() {
        return new WaterRevenueBusinessServices().waterRevenueBill(beans.getBeanProvider(WaterRevenueQueryService.class));
    }

    private AiWorkflowBusinessService balance() {
        return new WaterRevenueBusinessServices().waterRevenueBalance(beans.getBeanProvider(WaterRevenueQueryService.class));
    }

    private static WaterBillResult billResult(String amount, String message) {
        return new WaterBillResult(true, "0012", "Private name", null, amount, null, null, "Raw summary", message, List.of());
    }

    private static WaterBalanceResult balanceResult(String amount, String message) {
        return new WaterBalanceResult(true, "0012", "Private name", null, amount, null, "202008", "Raw summary", message);
    }
}
