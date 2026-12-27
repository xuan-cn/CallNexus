package org.dromara.esl.infrastructure;

import org.dromara.agent.runtime.QueueAgentRuntimeConfig;
import org.dromara.resource.freeswitch.xml.dialplan.FreeSwitchDialplanXmlRenderer;
import org.dromara.resource.phone.domain.response.PhoneNumberDialplanRouteResponse;
import org.dromara.resource.queue.domain.response.CallQueueDialplanResponse;
import org.dromara.resource.sip.domain.response.SipDirectoryAccountResponse;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

@Tag("dev")
class AgentPcmaDialStringTest {
    private final FreeSwitchDialplanXmlRenderer renderer = new FreeSwitchDialplanXmlRenderer();

    @Test
    void queueContactKeepsConfiguredTimeout() {
        var service = new FreeSwitchCallQueueRuntimeSyncServiceImpl(null, null);
        var agent = new QueueAgentRuntimeConfig(1L, "test", "1001", "1001", "example.test",
            1, 1, 27, 3, 0, null, null);
        assertEquals("[leg_timeout=27,absolute_codec_string=PCMA]user/1001@example.test",
            service.contactDialString(agent));
    }

    @Test
    void directAndStickyCallsLimitOnlyTheBridgeLeg() {
        var account = new SipDirectoryAccountResponse();
        account.setExtension("1001");
        account.setAuthUsername("1001");
        account.setDomain("example.test");
        var route = new PhoneNumberDialplanRouteResponse();
        route.setNumber("12345");
        var queue = new CallQueueDialplanResponse();
        queue.setQueueCode("queue_test");
        queue.setStickyAgentEnabled(true);
        queue.setStickyAgentTarget("1001@example.test");
        String bridge = "application=\"bridge\" data=\"[absolute_codec_string=PCMA]user/1001@example.test\"";
        assertTrue(renderer.renderInternalExtensionRoute(account, "default", null, null).contains(bridge));
        String sticky = renderer.renderQueueRoute(route, queue, "public");
        assertTrue(sticky.contains(bridge));
        assertTrue(sticky.contains("queue_test@default"));
    }
}
