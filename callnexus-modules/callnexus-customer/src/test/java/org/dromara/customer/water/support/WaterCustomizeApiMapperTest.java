package org.dromara.customer.water.support;

import org.dromara.customer.water.domain.dto.WaterDtos;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class WaterCustomizeApiMapperTest {

    @Test
    void createBodyKeepsBusinessKeyAndFormFields() {
        WaterDtos.TicketPushRequest req = new WaterDtos.TicketPushRequest();
        req.setTicketNo("TK20261225001");
        req.setUrgency("普通");
        req.setDistrict("城东区");
        req.setBizCategory("业务报修");
        req.setBizTopic("管道故障");
        req.setCallSource("USER");
        req.setContactName("张三");
        req.setCallerNumber("13800138000");
        req.setAddress("城东区五四大街12号");
        req.setIssueDescription("管道冒水");

        Map<String, Object> body = WaterCustomizeApiMapper.toCreateBody(req, "u100", "智能客服");
        assertEquals("TK20261225001", body.get("business_key"));
        assertEquals("", body.get("_next_assignee"));
        assertEquals("TK20261225001", body.get("LSH"));
        assertEquals("东区", body.get("QY"));
        assertEquals("u100", body.get("creator_id"));
        assertEquals("智能客服", body.get("creator_nm"));
    }

    @Test
    void terminateBodyUsesDocumentFields() {
        WaterDtos.TicketSecondaryOpRequest req = new WaterDtos.TicketSecondaryOpRequest();
        req.setOperatorName("李四");
        req.setOperatorId("88");
        req.setContent("填错重发");
        Map<String, Object> body = WaterCustomizeApiMapper.toTerminateBody(req);
        assertEquals("李四", body.get("complete_nm"));
        assertEquals("88", body.get("complete_id"));
        assertEquals("填错重发", body.get("message"));
    }

    @Test
    void readsCodeZeroAndHistoryTaskName() {
        Map<String, Object> instance = new LinkedHashMap<>();
        instance.put("businessKey", "TK20261225001");
        instance.put("state", "ACTIVE");
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("name", "现场处理中");
        row.put("processInstance", instance);
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("Code", 0);
        envelope.put("Message", "OK");
        envelope.put("Response", row);

        assertTrue(WaterCustomizeApiMapper.accepted(envelope));
        WaterDtos.DispatchStatusView view = WaterCustomizeApiMapper.toStatusView(envelope, "TK20261225001", null);
        assertEquals("处理中", view.getStatus());
        assertEquals("TK20261225001", view.getExternalTicketNo());
    }

    @Test
    void defaultAdapterUsesCustomizeUnlessConfiguredUnibpm() {
        assertTrue(WaterCustomizeApiMapper.useCustomizeApi("/bpm/customize-api/{processId}/create-order/", "", ""));
        assertTrue(WaterCustomizeApiMapper.useCustomizeApi("/hddev/api/unibpm/task/{processCode}/start.json", "unibpm", ""));
        assertFalse(WaterCustomizeApiMapper.useCustomizeApi("/hddev/api/unibpm/task/x/start.json", "unibpm", "hotline"));
        assertEquals("pipe-hotline", WaterCustomizeApiMapper.resolveProcessId(
            "/bpm/customize-api/pipe-hotline/create-order/", ""));
    }
}
