package org.dromara.ai.service.impl;

import lombok.extern.slf4j.Slf4j;
import org.dromara.ai.domain.AiAgent;

import java.util.function.BiFunction;

@Slf4j
final class TicketAnalysisRouting {
    private TicketAnalysisRouting() {}

    // Only retry the model request, never validation, persistence or ticket submission.
    static <T> T execute(AiAgent agent, BiFunction<Long, Integer, T> call) {
        Long realtime = agent.getChatModelId();
        Long selected = agent.getTicketAnalysisModelId();
        Integer limit = agent.getTicketAnalysisMaxTokens();
        try {
            return call.apply(selected == null ? realtime : selected, limit == null ? agent.getMaxOutputTokens() : limit);
        } catch (RuntimeException ex) {
            if (!Boolean.TRUE.equals(agent.getTicketAnalysisFallback()) || selected == null
                || realtime == null || selected.equals(realtime)) throw ex;
            log.warn("工单分析切换模型 agentId={} modelId={} fallbackModelId={} errorType={}",
                agent.getId(), selected, realtime, ex.getClass().getSimpleName());
            return call.apply(realtime, agent.getMaxOutputTokens());
        }
    }
}
