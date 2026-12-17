package org.dromara.call.service.impl;

import cn.hutool.extra.spring.SpringUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.dromara.agent.service.CallCenterResourceQueryService;
import org.dromara.call.constant.EslEventNames;
import org.dromara.call.constant.EslHeaders;
import org.dromara.call.domain.*;
import org.dromara.call.mapper.CallEventMapper;
import org.dromara.call.mapper.CallRecordMapper;
import org.dromara.call.mapper.CallSessionMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class QueueEventApplicationServiceImplTest {
    private final CallRecordMapper records = mock(CallRecordMapper.class);
    private final CallSessionMapper sessions = mock(CallSessionMapper.class);
    private final CallEventMapper events = mock(CallEventMapper.class);
    private final CallCenterResourceQueryService resources = mock(CallCenterResourceQueryService.class);
    private final QueueEventApplicationServiceImpl service = new QueueEventApplicationServiceImpl(
        records, null, sessions, events, null, null, resources, null, null);
    private final CallCenterResourceQueryService.QueueInfo queue = new CallCenterResourceQueryService.QueueInfo(
        123L, "Q01", "Queue", 0, 300, "NONE", null, null, null, false);

    private TelephonyEvent execute(Map<String, String> headers) {
        return new TelephonyEvent(7L, EslEventNames.CHANNEL_EXECUTE, "leg", null, null, null, headers);
    }

    private void prepareSession() {
        var leg = new CallRecord();
        leg.setSessionId(42L);
        when(records.selectOne(any())).thenReturn(leg);
        var session = new CallSession();
        session.setTenantId("tenant");
        when(sessions.selectById(42L)).thenReturn(session);
    }

    @Test
    void aiQueueEntryBeforeRingingAndCallerAbandonment() throws Exception {
        try (var spring = mockStatic(SpringUtil.class)) {
            var mapper = new ObjectMapper();
            spring.when(() -> SpringUtil.getBean(ObjectMapper.class)).thenReturn(mapper);
            prepareSession();
            when(resources.findQueueByCode("Q01@default", 7L, "tenant")).thenReturn(queue);
            var event = execute(Map.of(EslHeaders.APPLICATION, "callcenter",
                EslHeaders.APPLICATION_DATA, "Q01@default", EslHeaders.VARIABLE_CALLNEXUS_AI_ACTIVE, "false"));
            service.recordQueueEntryOnExecute(event);
            var entry = ArgumentCaptor.forClass(CallEvent.class);
            verify(events).insert(entry.capture());
            assertEquals("QUEUE_IN", entry.getValue().getEventType());
            assertEquals(42L, entry.getValue().getSessionId());
            var metadata = mapper.readTree(entry.getValue().getMetadataJson());
            assertEquals(123L, metadata.path("queueId").asLong());
            assertEquals("ai_transfer", metadata.path("source").asText());

            when(events.selectOne(any())).thenReturn(entry.getValue());
            service.recordQueueEntryOnExecute(event);
            verify(events, times(1)).insert(any(CallEvent.class));

            when(events.exists(any())).thenReturn(true, false);
            service.recordQueueTerminationIfUnanswered(42L, "leg", "ORIGINATOR_CANCEL");
            verify(events).insert(argThat((CallEvent e) -> "ABANDON".equals(e.getEventType())));
        }
    }

    @Test
    void ordinaryQueueAndIncompleteTransfersAreNotRecorded() {
        service.recordQueueEntryOnExecute(execute(Map.of(EslHeaders.APPLICATION, "callcenter",
            EslHeaders.APPLICATION_DATA, "Q01@default")));
        service.recordQueueEntryOnExecute(execute(Map.of(EslHeaders.APPLICATION, "callcenter",
            EslHeaders.VARIABLE_CALLNEXUS_AI_ACTIVE, "false")));
        verifyNoInteractions(records, sessions, events, resources);
    }

    @Test
    void ivrUsesExplicitQueueId() {
        try (var spring = mockStatic(SpringUtil.class)) {
            spring.when(() -> SpringUtil.getBean(ObjectMapper.class)).thenReturn(new ObjectMapper());
            prepareSession();
            when(resources.findQueueById(123L, 7L)).thenReturn(queue);
            service.recordQueueEntryOnExecute(execute(Map.of(EslHeaders.APPLICATION, "callcenter",
                EslHeaders.VARIABLE_CALLNEXUS_IVR_QUEUE_ID, "123", EslHeaders.VARIABLE_CALLNEXUS_AI_ACTIVE, "false")));
            verify(resources).findQueueById(123L, 7L);
            verify(events).insert(any(CallEvent.class));
        }
    }
}
