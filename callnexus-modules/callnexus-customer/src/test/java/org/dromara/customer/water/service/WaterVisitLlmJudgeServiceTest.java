package org.dromara.customer.water.service;

import org.dromara.customer.water.domain.dto.WaterVisitPolicyDtos;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WaterVisitLlmJudgeServiceTest {

    @Test
    void parseDecision_aiWhenAllPass() {
        WaterVisitPolicyDtos.DecisionView view = WaterVisitLlmJudgeService.parseDecision(
            "{\"channel\":\"AI\",\"failed\":[],\"reason\":\"全部符合\"}",
            List.of("非常紧急的先人工")
        );
        assertNotNull(view);
        assertEquals("AI", view.getChannel());
        assertTrue(view.getReason().contains("大模型"));
    }

    @Test
    void parseDecision_manualWhenFailedListed() {
        WaterVisitPolicyDtos.DecisionView view = WaterVisitLlmJudgeService.parseDecision(
            "前置废话 {\"channel\":\"AI\",\"failed\":[\"媒体来电先人工\"],\"reason\":\"命中媒体\"} 后缀",
            List.of("媒体来电先人工")
        );
        assertNotNull(view);
        assertEquals("MANUAL", view.getChannel());
        assertTrue(view.getReason().contains("大模型"));
    }

    @Test
    void parseDecision_nullOnGarbage() {
        assertNull(WaterVisitLlmJudgeService.parseDecision("not-json", List.of("x")));
        assertNull(WaterVisitLlmJudgeService.parseDecision("", List.of("x")));
    }
}
