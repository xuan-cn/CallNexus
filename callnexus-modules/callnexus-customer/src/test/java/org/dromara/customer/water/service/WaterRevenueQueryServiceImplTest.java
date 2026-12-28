package org.dromara.customer.water.service;

import org.dromara.customer.water.domain.dto.WaterDtos;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import org.dromara.common.core.exception.ServiceException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("dev")
class WaterRevenueQueryServiceImplTest {
    private final WaterIntegrationService integration = mock(WaterIntegrationService.class);
    private final WaterRevenueQueryServiceImpl service =
        new WaterRevenueQueryServiceImpl(integration, mock(WaterArrearsOutageService.class));

    @Test
    void distinguishesMissingBalanceFromReportedZero() {
        when(integration.billing("0012", "AI", null)).thenReturn(billing("成功", null), billing("成功", " 0.00 "));

        assertThatThrownBy(() -> service.queryBalance("0012")).isInstanceOf(ServiceException.class);

        var zero = service.queryBalance("0012");
        assertThat(zero.ok()).isTrue();
        assertThat(zero.balance()).isEqualTo("0.00");
    }

    @Test
    void billingTimeoutPropagatesInsteadOfReturningAFailedResult() {
        when(integration.billing("0012", "AI", null)).thenThrow(new ServiceException("customer api failed: timeout"));
        assertThatThrownBy(() -> service.queryBalance("0012"))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("timeout");
    }

    @Test
    void preservesNoDataWithoutInventingAnAmount() {
        when(integration.billing("0012", "AI", null)).thenReturn(billing("暂无账单数据", null));

        var result = service.queryBalance("0012");
        assertThat(result.ok()).isTrue();
        assertThat(result.message()).isEqualTo("暂无账单数据");
        assertThat(result.balance()).isNull();
    }

    @Test
    void readsBalanceEvenWhenThereIsNoOutstandingBill() {
        when(integration.billing("0012", "AI", null)).thenReturn(billing("暂无账单数据", "82.00"));

        var result = service.queryBalance("0012");
        assertThat(result.ok()).isTrue();
        assertThat(result.message()).isEqualTo("成功");
        assertThat(result.balance()).isEqualTo("82.00");
    }

    private static WaterDtos.BillingResult billing(String code, String balance) {
        var result = new WaterDtos.BillingResult();
        result.setResponseCode(code);
        result.setBalance(balance);
        return result;
    }
}
