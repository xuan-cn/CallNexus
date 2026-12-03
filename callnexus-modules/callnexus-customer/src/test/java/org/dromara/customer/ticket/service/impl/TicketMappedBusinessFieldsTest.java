package org.dromara.customer.ticket.service.impl;

import org.dromara.customer.ticket.domain.Ticket;
import org.dromara.customer.ticket.domain.response.TicketResponse;
import org.dromara.customer.ticket.mapper.TicketMapper.TicketBusinessFields;
import org.dromara.customer.ticket.mapper.TicketMapper.TicketBusinessOption;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class TicketMappedBusinessFieldsTest {
    @Test
    void showsMappedOptionNamesWithoutChangingStoredValues() {
        var ticket = new TicketResponse();
        ticket.setBizCategory("repair");
        ticket.setBizTopic("pipelineFault");
        TicketApplicationServiceImpl.applyBusinessLabels(ticket, List.of(
            new TicketBusinessOption(1L, "category", "repair", "报修", "category", "topic"),
            new TicketBusinessOption(1L, "topic", "pipelineFault", "管道故障", "category", "topic"),
            new TicketBusinessOption(1L, "bizTopic", "pipelineFault", "旧主题", "category", "topic")));
        assertEquals("报修", ticket.getBizCategoryLabel());
        assertEquals("管道故障", ticket.getBizTopicLabel());
        assertEquals("pipelineFault", ticket.getBizTopic());
    }

    @Test
    void doesNotGuessLabelsIfLegacyOptionsConflictOrSpellingDiffers() {
        var ticket = new TicketResponse();
        ticket.setBizCategory("repair");
        ticket.setBizTopic("pipelineFault");
        TicketApplicationServiceImpl.applyBusinessLabels(ticket, List.of(
            new TicketBusinessOption(1L, "level1", "repair", "报修", null, null),
            new TicketBusinessOption(1L, "bizCategory", "repair", "维修", null, null),
            new TicketBusinessOption(1L, "bizTopic", "pipelinefault", "管道故障", null, null)));
        assertNull(ticket.getBizCategoryLabel());
        assertNull(ticket.getBizTopicLabel());
    }

    @Test
    void copiesMappedValuesWithoutOverwritingAnExplicitCategory() {
        var ticket = new Ticket();
        ticket.setBizCategory("REPAIR");
        TicketApplicationServiceImpl.fillMappedBusinessFields(ticket,
            Map.of("type", "COMPLAINT", "sub", "PIPE", "area", "EAST"),
            new TicketBusinessFields("type", "sub", "area"));
        assertEquals("REPAIR", ticket.getBizCategory());
        assertEquals("PIPE", ticket.getBizTopic());
        assertEquals("EAST", ticket.getDistrict());
    }
}
