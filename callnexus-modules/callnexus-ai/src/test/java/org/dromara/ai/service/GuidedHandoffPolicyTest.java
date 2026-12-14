package org.dromara.ai.service;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("dev")
class GuidedHandoffPolicyTest {
    private final GuidedHandoffPolicy policy = new GuidedHandoffPolicy("support",
        "请找值班人员\n帮我找工作人员", null);

    @Test
    void convertsEachAssistantsTimeoutToMillisecondsAndDefaultsMissingValues() {
        assertEquals(5000L, policy.faultTimeoutMillis());
        assertEquals(8000L, new GuidedHandoffPolicy("support", "", 8).faultTimeoutMillis());
        assertEquals(1000L, new GuidedHandoffPolicy("support", "", 1).faultTimeoutMillis());
        assertEquals(60_000L, new GuidedHandoffPolicy("support", "", 60).faultTimeoutMillis());
        assertEquals(5000L, new GuidedHandoffPolicy("support", "", 61).faultTimeoutMillis());
    }

    @Test
    void builtInAndCustomWholePhrasesTolerateSpeechPunctuation() {
        assertTrue(policy.matches("请帮我，转人工！"));
        assertTrue(policy.matches("请找值班人员。"));
        assertTrue(policy.matches("帮我找工作人员"));
    }

    @Test
    void complaintsNegationAndQuestionAreNotSubstringMatches() {
        assertFalse(policy.matches("我要投诉，昨天也没水"));
        assertFalse(policy.matches("不要转人工"));
        assertFalse(policy.matches("人工几点上班"));
        assertFalse(policy.matches("快点帮我查"));
        assertFalse(policy.matches("！？"));
        assertFalse(policy.matches(null));
    }
}
