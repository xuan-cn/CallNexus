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
        req.setUrgency("\u666e\u901a");
        req.setDistrict("\u57ce\u4e1c\u533a");
        req.setBizCategory("\u4e1a\u52a1\u62a5\u4fee");
        req.setBizTopic("\u7ba1\u9053\u6545\u969c");
        req.setCallSource("USER");
        req.setContactName("\u5f20\u4e09");
        req.setCallerNumber("13800138000");
        req.setAddress("\u9752\u6d77\u7701\u897f\u5b81\u5e02\u6e5f\u4e2d\u533a\u591a\u5df4\u9547XX\u8def1\u53f7");
        req.setIssueDescription("\u7ba1\u9053\u5192\u6c34");
        req.setPushedAt("2023-06-12 10:35:00");
        req.setCallTime("2023-06-12 10:30:00");

        Map<String, Object> body = WaterUnibpmTicketMapper.toStartBody(req, "63eda354350ad61827aa5723", "\u5f20\u4e09");
        assertEquals("72007", body.get("LSH"));
        assertEquals("\u4e00\u822c", body.get("JJCD"));
        assertEquals("\u4e1c\u533a", body.get("QY"));
        assertEquals("\u4e1a\u52a1\u62a5\u4fee", body.get("WTLX"));
        assertEquals("\u7ba1\u9053\u6545\u969c", body.get("YWZT"));
        assertEquals("\u7528\u6237", body.get("LY"));
        assertEquals("\u5f20\u4e09", body.get("LXR"));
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
        assertEquals("\u4e1c\u533a", WaterUnibpmTicketMapper.mapArea("\u57ce\u4e1c\u533a", null));
        assertEquals("\u4e1c\u533a", WaterUnibpmTicketMapper.mapArea("\u4e1c\u533a", null));
        assertEquals("\u591a\u5df4", WaterUnibpmTicketMapper.mapArea("\u591a\u5df4", null));
        assertEquals("\u6d77\u6e56\u65b0\u533a",
            WaterUnibpmTicketMapper.mapArea(null, "\u897f\u5b81\u5e02\u6d77\u6e56\u65b0\u533a\u67d0\u67d0\u8def"));
        assertEquals("\u4e1c\u533a", WaterUnibpmTicketMapper.resolveAreaRequired("\u57ce\u4e1c\u533a", ""));
        assertThrows(IllegalArgumentException.class,
            () -> WaterUnibpmTicketMapper.resolveAreaRequired("", "\u897f\u5b81\u5e02\u67d0\u67d0\u8def\u65e0\u7247\u533a"));
    }
}
