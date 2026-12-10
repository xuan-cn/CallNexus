package org.dromara.call.service.impl;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

@Tag("dev")
class OutboundCallRecordNumbersTest {
    @Test
    void prefersTheLineOverTheExtensionAndCustomerNumber() {
        assertEquals("4000010000", CallRecordApplicationServiceImpl.outboundSessionCaller(
            "13800138000", "1001", "4000010000", "13800138000", "13800138000", "1001"));
    }

    @Test
    void transferredLegWithoutLineDoesNotOverwriteTheStoredCaller() {
        assertEquals("4000010000", CallRecordApplicationServiceImpl.outboundSessionCaller(
            "13800138000", "1001", null, "13800138000", "13800138000", "4000010000"));
        assertNull(CallRecordApplicationServiceImpl.outboundSessionCaller(
            "13800138000", "13800138000", null, "13800138000", "13800138000", null));
    }
}
