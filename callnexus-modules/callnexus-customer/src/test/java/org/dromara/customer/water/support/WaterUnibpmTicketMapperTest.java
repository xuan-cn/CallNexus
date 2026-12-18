package org.dromara.customer.water.support;

import org.dromara.customer.water.domain.dto.WaterDtos;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class WaterUnibpmTicketMapperTest {

    @Test
    void mapsRequiredHotlineFields() {
        WaterDtos.TicketPushRequest req = new WaterDtos.TicketPushRequest();
        req.setTicketNo("72007");
        req.setUrgency("普通");
        req.setDistrict("城东区");
        req.setBizCategory("业务报修");
        req.setBizTopic("管道故障");
        req.setCallSource("USER");
        req.setContactName("张三");
        req.setCallerNumber("13800138000");
        req.setAddress("青海省西宁市湟中区多巴镇XX路1号");
        req.setIssueDescription("管道冒水");
        req.setPushedAt("2023-06-12 10:35:00");
        req.setCallTime("2023-06-12 10:30:00");

        Map<String, Object> body = WaterUnibpmTicketMapper.toStartBody(req, "63eda354350ad61827aa5723", "张三");
        assertEquals("72007", body.get("LSH"));
        assertEquals("一般", body.get("JJCD"));
        assertEquals("东区", body.get("QY"));
        assertEquals("业务报修", body.get("WTLX"));
        assertEquals("管道故障", body.get("YWZT"));
        assertEquals("用户", body.get("LY"));
        assertEquals("张三", body.get("LXR"));
        assertEquals("13800138000", body.get("LXDH"));
        assertEquals("63eda354350ad61827aa5723", body.get("creator_id"));
        assertEquals("2023-06-12 10:30:00", body.get("LDSJ"));
        assertEquals("2023-06-12 10:35:00", body.get("TJSJ"));
    }

    @Test
    void resolvesProcessCodeFromPathOrRemark() {
        assertEquals("evt01", WaterUnibpmTicketMapper.resolveProcessCode(
            "/hddev/api/unibpm/task/evt01/start.json", ""));
        assertEquals("fromRemark", WaterUnibpmTicketMapper.resolveProcessCode(
            "/hddev/api/unibpm/task/{processCode}/start.json", "fromRemark"));
        assertEquals("", WaterUnibpmTicketMapper.resolveProcessCode(
            "/hddev/api/unibpm/task/{processCode}/start.json", ""));
        assertTrue(WaterUnibpmTicketMapper.isUnibpmPath("/hddev/api/unibpm/task/x/start.json"));
    }

    @Test
    void mapsEventAreaTxtToPartnerDropdown() {
        assertEquals("东区", WaterUnibpmTicketMapper.mapArea("城东区", null));
        assertEquals("东区", WaterUnibpmTicketMapper.mapArea("东区", null));
        assertEquals("多巴", WaterUnibpmTicketMapper.mapArea("多巴", null));
        assertEquals("海湖新区", WaterUnibpmTicketMapper.mapArea(null, "西宁市海湖新区某某路"));
        assertEquals("东区", WaterUnibpmTicketMapper.resolveAreaRequired("城东区", ""));
        assertThrows(IllegalArgumentException.class,
            () -> WaterUnibpmTicketMapper.resolveAreaRequired("", "西宁市某某路无片区"));
    }
}
