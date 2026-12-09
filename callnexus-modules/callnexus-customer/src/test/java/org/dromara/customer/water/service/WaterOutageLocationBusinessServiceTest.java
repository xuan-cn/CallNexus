package org.dromara.customer.water.service;

import org.dromara.ai.workflow.AiWorkflowBusinessService.Status;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.customer.water.mapper.WaterOutageNoticeMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@Tag("dev")
class WaterOutageLocationBusinessServiceTest {
    private final WaterOutageNoticeMapper mapper = mock(WaterOutageNoticeMapper.class);
    private final WaterOutageLocationBusinessService service = new WaterOutageLocationBusinessService(mapper);

    @Test
    void rejectsMissingLocationAndDoesNotQueryWithoutTenant() {
        assertThat(service.query(Map.of()).status()).isEqualTo(Status.NEEDS_INPUT);
        try (var tenant = mockStatic(TenantHelper.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn(null);
            assertThat(service.query(Map.of("location", "Main Street")).status()).isEqualTo(Status.TEMP_FAILURE);
        }
        verifyNoInteractions(mapper);
    }

    @Test
    void doesNotChooseAnAnnouncementForAnAmbiguousOrMissingLocation() {
        try (var tenant = mockStatic(TenantHelper.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn("tenant-a");
            when(mapper.findPublicLocationKeys("tenant-a", "Main Street")).thenReturn(List.of("street-1", "street-2"));
            assertThat(service.query(Map.of("location", "Main Street")).status()).isEqualTo(Status.NEEDS_INPUT);
            when(mapper.findPublicLocationKeys("tenant-a", "Unknown")).thenReturn(List.of());
            assertThat(service.query(Map.of("location", "Unknown")).status()).isEqualTo(Status.NOT_FOUND);
            verify(mapper, never()).findPublicAnnouncementForLocation(anyString(), anyString(), anyString());
        }
    }

    @Test
    void returnsOnlyThePublicAnnouncementForTheMatchedPlace() {
        try (var tenant = mockStatic(TenantHelper.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn("tenant-a");
            when(mapper.findPublicLocationKeys("tenant-a", "East Main Street")).thenReturn(List.of("street-1"));
            when(mapper.findPublicAnnouncementForLocation("tenant-a", "East Main Street", "street-1"))
                .thenReturn(" Work on the north section. ");
            var result = service.query(Map.of("location", " East Main Street "));
            assertThat(result.status()).isEqualTo(Status.SUCCESS);
            assertThat(result.outputs()).containsExactlyEntriesOf(Map.of("announcement", "Work on the north section."));
        }
    }
}
