package org.dromara.customer.water.service;

import org.dromara.common.core.exception.ServiceException;
import org.dromara.customer.ticket.domain.Ticket;
import org.dromara.customer.ticket.mapper.TicketMapper.DispatchDepartment;
import org.dromara.customer.water.domain.dto.WaterDtos.TicketPushRequest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class WaterDispatchDepartmentTest {
    @Test
    void usesExternalCodeOfConfirmedDepartmentInsteadOfOriginalDepartment() {
        var ticket = new Ticket();
        ticket.setAssignDeptCode("OLD");
        var request = new TicketPushRequest();
        WaterIntegrationService.fillPushDepartment(request, ticket, new DispatchDepartment("SYS_DEPT_1", "管网", "EXT_1"));
        assertEquals("EXT_1", request.getSuggestedDeptCode());
        assertEquals("管网", request.getSuggestedDeptName());
    }

    @Test
    void usesRecommendationMappingWhenNoOtherDepartmentIsSet() {
        var request = new TicketPushRequest();
        WaterIntegrationService.fillPushDepartment(request, new Ticket(), new DispatchDepartment(null, "水表", "EXT_2"));
        assertEquals("EXT_2", request.getSuggestedDeptCode());
    }

    @Test
    void doesNotUseEarlierDepartmentWhenConfirmedMappingIsMissingOrSendAnInternalCode() {
        var ticket = new Ticket();
        ticket.setAssignDeptCode("OLD");
        assertThrows(ServiceException.class, () -> WaterIntegrationService.fillPushDepartment(new TicketPushRequest(), ticket,
            new DispatchDepartment("SYS_DEPT_1", "水表", null)));
        var request = new TicketPushRequest();
        request.setSuggestedDeptCode("SYS_DEPT_1");
        assertThrows(ServiceException.class, () -> WaterIntegrationService.fillPushDepartment(request, ticket, null));
    }
}
