package org.dromara.esl.infrastructure;

import org.dromara.call.domain.CallOriginateContext;
import org.dromara.call.domain.EslEndpoint;
import org.dromara.call.domain.OutboundRoute;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

@Tag("dev")
class FreeSwitchAgentOriginateRecordingTest {
    private static final String AGENT_UUID = "73efac24-cc27-478b-9a02-6da58ba88b02";
    private static final String BUSINESS_ID = "f12bb41f-e357-4c9c-bd65-b9cab7878428";
    private static final String PATH = "/var/lib/freeswitch/recordings/" + AGENT_UUID + ".wav";
    private final EslEndpoint endpoint = new EslEndpoint("127.0.0.1", 8021, "test", "example.test");
    private final FreeSwitchEslCommandGateway gateway = new FreeSwitchEslCommandGateway();

    @Test
    void externalCallRecordsAndUploadsOnlyOnTheCustomerLeg() {
        var context = new CallOriginateContext(BUSINESS_ID, null, null, null, null, null, null);
        String command = gateway.buildAgentOriginateCommand(endpoint, AGENT_UUID, "1001", "13900000001",
            OutboundRoute.external("test-gw", "60222"), context);
        String calledLeg = assertRecordingPlacement(command, BUSINESS_ID);
        assertTrue(calledLeg.contains("[callnexus_business_call_id=" + BUSINESS_ID
            + ",callnexus_direction=OUTBOUND,callnexus_original_caller=1001,callnexus_original_called=13900000001,"));
        assertTrue(calledLeg.contains("]sofia/gateway/test-gw/13900000001"));
    }

    @Test
    void internalCalledLegKeepsItsMetadataAlongsideRecordingVariables() {
        String command = gateway.buildAgentOriginateCommand(endpoint, AGENT_UUID, "1001", "1002",
            OutboundRoute.internal(), CallOriginateContext.empty());
        String calledLeg = assertRecordingPlacement(command, AGENT_UUID);
        assertTrue(calledLeg.contains("callnexus_direction=INTERNAL,callnexus_original_caller=1001,callnexus_original_called=1002"));
        assertTrue(calledLeg.endsWith("]user/1002@example.test)"));
    }

    private static String assertRecordingPlacement(String command, String businessId) {
        int bridge = command.indexOf(" &bridge(");
        assertTrue(bridge > 0, command);
        String agent = command.substring(0, bridge);
        assertTrue(agent.contains("origination_uuid=" + AGENT_UUID));
        assertFalse(agent.contains("record_session"));
        assertFalse(agent.contains("api_hangup_hook"));
        String called = command.substring(bridge);
        assertTrue(called.contains("RECORD_STEREO=true,record_sample_rate=8000"));
        assertTrue(called.contains("recording_follow_transfer=true"));
        assertTrue(called.contains("execute_on_answer=record_session::" + PATH));
        assertTrue(called.contains("api_hangup_hook='bg_system /opt/callnexus/bin/upload-recording.sh " + businessId + " " + PATH + "'"));
        return called;
    }
}
