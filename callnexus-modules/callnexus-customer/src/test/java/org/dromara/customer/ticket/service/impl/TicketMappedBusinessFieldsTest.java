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
            Map.of("type", "COMPLAINT", "sub", "PIPE", "area", "EAST", "desc", "漏水", "acc", "A1", "phone", "139"),
            new TicketBusinessFields("type", "sub", "area", "desc", "acc", "phone"));
        assertEquals("REPAIR", ticket.getBizCategory());
        assertEquals("PIPE", ticket.getBizTopic());
        assertEquals("EAST", ticket.getDistrict());
        assertEquals("漏水", ticket.getCallReason());
        assertEquals("A1", ticket.getAccountNo());
        assertEquals("139", ticket.getCallerNumber());
    }

    @Test
    void syncsBasicsFromConfiguredFieldCodesIntoTicketColumns() {
        var ticket = new Ticket();
        ticket.setTicketKind("simple");
        TicketApplicationServiceImpl.fillMappedBusinessFields(ticket, Map.of(
            "fld_cat", "repair",
            "fld_topic", "pipelineFault",
            "fld_desc", "马路冒水",
            "fld_phone", "13900001111",
            "accountNo", "A001"
        ), new TicketBusinessFields(
            "fld_cat", "fld_topic", "fld_region", "fld_desc", "accountNo", "fld_phone"));
        TicketApplicationServiceImpl.ensureTicketKindByCategory(ticket);

        assertEquals("repair", ticket.getBizCategory());
        assertEquals("pipelineFault", ticket.getBizTopic());
        assertEquals("马路冒水", ticket.getCallReason());
        assertEquals("13900001111", ticket.getCallerNumber());
        assertEquals("A001", ticket.getAccountNo());
        // 显式简易办结不得被报修类别改写成正式单
        assertEquals("simple", ticket.getTicketKind());
    }

    @Test
    void blanksTicketKindBecomesFormalForRepairCategory() {
        var ticket = new Ticket();
        ticket.setBizCategory("业务报修");
        TicketApplicationServiceImpl.ensureTicketKindByCategory(ticket);
        assertEquals("formal", ticket.getTicketKind());
    }
}
