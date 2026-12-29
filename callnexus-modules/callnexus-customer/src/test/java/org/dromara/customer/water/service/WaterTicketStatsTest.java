package org.dromara.customer.water.service;

import org.dromara.customer.ticket.domain.Ticket;
import org.dromara.customer.ticket.domain.TicketStatus;
import org.dromara.customer.water.domain.WaterTicketDispatch;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@org.junit.jupiter.api.Tag("dev")
class WaterTicketStatsTest {

    private static Ticket internal(long id, String node, TicketStatus status) {
        Ticket t = new Ticket();
        t.setId(id);
        t.setTicketKind("formal");
        t.setHandlePath("INTERNAL");
        t.setAssignDeptName("生产管理部");
        t.setCurrentNodeName(node);
        t.setTicketStatus(status);
        return t;
    }

    private static WaterTicketStats.Fact fact(Ticket t, WaterTicketDispatch d, String cat) {
        List<WaterTicketDispatch> merged = WaterTicketStats.mergeDispatches(List.of(t), d == null ? List.of() : List.of(d));
        return WaterTicketStats.fact(t, merged.isEmpty() ? null : merged.get(0), cat, "", "城东区");
    }

    @Test
    void uncategorizedSimpleTicketCountsAsConsult() {
        Ticket t = new Ticket();
        t.setTicketKind("simple");
        t.setTitle("用户咨询欠费信息");
        t.setTicketStatus(TicketStatus.RESOLVED);
        WaterTicketStats.Fact f = fact(t, null, "");
        assertTrue(f.consult());
        assertTrue(f.finished());
        assertEquals("缴费信息查询", f.topic());
        assertFalse(fact(t, null, "业务投诉").consult());
    }

    @Test
    void aggregatesInternalAndSecondaryTickets() {
        Ticket closed = internal(1, "办结", TicketStatus.RESOLVED);
        closed.setArrivalOnTime("及时");
        closed.setCloseSatisfaction("未评价");
        closed.setAiSatisfaction("不满意");
        closed.setResentFlag("是");
        closed.setVisitStatus("NONE");
        Ticket reported = internal(2, "上报", TicketStatus.PROCESSING);
        Ticket stopped = internal(3, "终止", TicketStatus.CLOSED);
        stopped.setTerminatedFlag("是");
        Ticket pipe = internal(4, null, TicketStatus.RESOLVED);
        pipe.setHandlePath("SECONDARY");
        WaterTicketDispatch d = new WaterTicketDispatch();
        d.setTicketId(4L);
        d.setDispatchStatus("办结");
        d.setArrivalOnTime("是");
        d.setSatisfaction("一般");
        d.setOvertime("是");
        d.setQualified("否");
        pipe.setVisitStatus("DONE");

        List<WaterTicketStats.Fact> facts = List.of(fact(closed, null, "业务报修"), fact(reported, null, "业务报修"),
            fact(stopped, null, "业务投诉"), fact(pipe, d, "业务投诉"));
        assertEquals("是", d.getArrivalOnTime());

        WaterTicketStats.Agg a = WaterTicketStats.agg(facts, WaterTicketStats.Fact::formal);
        assertEquals(4, a.total);
        assertEquals(1, a.open());
        assertEquals(1, a.terminated);
        assertEquals(50.0, a.finishRate());
        assertEquals(50.0, a.ontimeRate());
        assertEquals(50.0, a.satRate());
        assertEquals(100.0, a.repairRate());
        assertEquals(2L, a.byCategory.get("业务报修"));

        List<Map<String, Object>> sections = WaterTicketStats.sections(facts, List.of("城东区", "城西区"));
        assertEquals(8, sections.size());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> overview = (List<Map<String, Object>>) sections.get(0).get("rows");
        Map<Object, Object> values = new java.util.HashMap<>();
        for (Map<String, Object> row : overview) {
            String key = (String) row.get("drillValue");
            values.put(key, row.get("valueRate"));
            // 明细条数应与分子一致
            assertEquals(row.get("part"), facts.stream().filter(f -> WaterTicketStats.matches(f, "formal", "rate", key)).count(), key);
        }
        assertEquals("50.0%", values.get("overtimeRate"));
        assertEquals("50.0%", values.get("passRate"));
        assertEquals("50.0%", values.get("onceRate"));
        assertEquals("100.0%", values.get("arriveRate"));
        assertEquals("25.0%", values.get("visitRate"));
        assertEquals("50.0%", values.get("complainRate"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> districts = (List<Map<String, Object>>) sections.stream()
            .filter(s -> "district".equals(s.get("key"))).findFirst().orElseThrow().get("rows");
        assertEquals("50.0%", districts.get(0).get("finishRate"));
        assertEquals(WaterTicketStats.NONE, districts.get(1).get("finishRate"));
        assertTrue(WaterTicketStats.matches(facts.get(0), "formal", "dept", "生产管理部"));
        assertTrue(WaterTicketStats.summary("本期", facts).contains("抢修率 100.0%"));
    }
}
