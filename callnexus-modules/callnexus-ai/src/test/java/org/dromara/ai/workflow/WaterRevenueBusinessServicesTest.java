package org.dromara.ai.workflow;

import org.dromara.ai.service.WaterRevenueQueryService;
import org.dromara.ai.service.model.WaterBillResult;
import org.dromara.ai.workflow.AiWorkflowBusinessService.Status;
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
    void queriesExactAccountDirectlyAndKeepsMissingDataDistinctFromNoDebt() {
        try (var tenant = mockStatic(TenantHelper.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn("t1");
            var capability = bill();
            when(revenue.queryBill("0012")).thenReturn(billResult("12.50", "成功"), billResult(null, "暂无账单数据"), billResult(null, "成功"));
            assertThat(capability.query(Map.of("accountNo", "0012")).outputs())
                .containsExactlyEntriesOf(Map.of("summary", "营收系统显示该户当前欠费12.5元。"));
            assertThat(capability.query(Map.of("accountNo", "0012")).status()).isEqualTo(Status.NOT_FOUND);
            assertThat(capability.query(Map.of("accountNo", "0012")).status()).isEqualTo(Status.TEMP_FAILURE);
            verify(revenue, times(3)).queryBill("0012");
        }
    }

    private AiWorkflowBusinessService bill() {
        return new WaterRevenueBusinessServices().waterRevenueBill(beans.getBeanProvider(WaterRevenueQueryService.class));
    }

    private static WaterBillResult billResult(String amount, String message) {
        return new WaterBillResult(true, "0012", "Private name", null, amount, null, null, "Raw summary", message, List.of());
    }
}
