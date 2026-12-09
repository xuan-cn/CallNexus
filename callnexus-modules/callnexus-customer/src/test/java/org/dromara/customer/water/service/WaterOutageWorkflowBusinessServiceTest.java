package org.dromara.customer.water.service;

import org.dromara.ai.workflow.AiWorkflowBusinessService.Status;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.customer.water.mapper.WaterOutageNoticeMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class WaterOutageWorkflowBusinessServiceTest {
    @Test
    void queriesOnlyTheCurrentTenantAndExactAccountWithoutFallback() {
        var mapper = mock(WaterOutageNoticeMapper.class);
        var service = new WaterOutageWorkflowBusinessService(mapper);
        assertThat(service.query(Map.of("accountNo", "unknown")).status()).isEqualTo(Status.NEEDS_INPUT);
        verifyNoInteractions(mapper);
        try (var tenant = mockStatic(TenantHelper.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn(null);
            assertThat(service.query(Map.of("accountNo", "0012")).status()).isEqualTo(Status.TEMP_FAILURE);
            verifyNoInteractions(mapper);
            tenant.when(TenantHelper::getTenantId).thenReturn("tenant-a");
            when(mapper.findPublicAnnouncementForAccount("tenant-a", "0012")).thenReturn("已公开内容");
            assertThat(service.query(Map.of("accountNo", "0012")).outputs()).containsExactlyEntriesOf(Map.of("announcement", "已公开内容"));
            assertThat(service.query(Map.of("accountNo", "12")).status()).isEqualTo(Status.NOT_FOUND);
        }
    }
}
