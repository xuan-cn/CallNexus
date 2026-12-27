package org.dromara.ai.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.LongAdder;

@Slf4j
public final class RealtimePool extends ThreadPoolTaskExecutor {
    private final LongAdder rejected = new LongAdder();

    public RealtimePool(String name, int threads, int capacity) {
        if (threads < 1 || capacity < 0) throw new IllegalArgumentException("Invalid pool limits: " + name);
        setCorePoolSize(threads);
        setMaxPoolSize(threads);
        setQueueCapacity(capacity);
        setThreadNamePrefix(name + "-");
        setRejectedExecutionHandler((task, pool) -> {
            rejected.increment();
            log.warn("AI_POOL_REJECT pool={} active={} queued={} rejected={}", name,
                pool.getActiveCount(), pool.getQueue().size(), rejected.sum());
            throw new RejectedExecutionException(name + " saturated");
        });
        setTaskDecorator(task -> {
            long queued = System.nanoTime();
            return () -> {
                log.info("AI_POOL pool={} active={} queued={} rejected={} waitUs={}", name,
                    getActiveCount(), getQueueSize(), rejected.sum(), (System.nanoTime() - queued) / 1000);
                task.run();
            };
        });
    }
}
