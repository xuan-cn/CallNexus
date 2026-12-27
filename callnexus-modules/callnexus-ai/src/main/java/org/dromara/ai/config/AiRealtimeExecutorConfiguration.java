package org.dromara.ai.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.util.concurrent.Executor;

@Configuration(proxyBeanMethods = false)
public class AiRealtimeExecutorConfiguration {
    @Bean("aiDecisionExecutor")
    public RealtimePool decisions(AiKnowledgeProperties properties) {
        return new RealtimePool("ai-decision", properties.getDecisionThreads(), properties.getDecisionCapacity());
    }

    @Bean("aiTtsConsumerExecutor")
    public RealtimePool consumers(AiKnowledgeProperties properties) {
        return new RealtimePool("ai-tts-consumer", properties.getTtsConsumerThreads(), properties.getTtsConsumerCapacity());
    }

    @Bean("aiTtsHttpExecutor")
    public RealtimePool synthesis(AiKnowledgeProperties properties) {
        return new RealtimePool("ai-tts-http", properties.getTtsHttpThreads(), properties.getTtsHttpCapacity());
    }


    @Bean("aiRealtimeExecutor")
    public Executor aiRealtimeExecutor(AiKnowledgeProperties properties) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        int workers = properties.getRealtimeWorkerThreads() == null
            ? 8
            : Math.max(2, properties.getRealtimeWorkerThreads());
        executor.setCorePoolSize(workers);
        executor.setMaxPoolSize(workers * 2);
        executor.setQueueCapacity(200);
        executor.setThreadNamePrefix("ai-realtime-");
        return executor;
    }

    @Bean("aiRealtimeIntentExecutor")
    public ThreadPoolTaskExecutor aiRealtimeIntentExecutor(AiKnowledgeProperties properties) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        int realtimeWorkers = properties.getRealtimeWorkerThreads() == null
            ? 8
            : Math.max(2, properties.getRealtimeWorkerThreads());
        int workers = Math.max(2, Math.min(8, realtimeWorkers / 2));
        executor.setCorePoolSize(workers);
        executor.setMaxPoolSize(workers);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix("ai-realtime-intent-");
        return executor;
    }

    @Bean("aiRealtimeScheduler")
    public ThreadPoolTaskScheduler aiRealtimeScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(2);
        scheduler.setThreadNamePrefix("ai-realtime-timer-");
        scheduler.setRemoveOnCancelPolicy(true);
        return scheduler;
    }
}
