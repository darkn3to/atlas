package com.dhruv.atlas.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@Configuration
public class OutboxExecutorConfig {
    @Bean(destroyMethod = "shutdown")
    public ThreadPoolExecutor outboxWorkerExecutor(
            @Value("${atlas.ingestion.min-threads}") int minWorkers,
            @Value("${atlas.ingestion.max-threads}") int maxWorkers,
            @Value("${atlas.ingestion.queue-capacity}") int capacity
    ) {
        return new ThreadPoolExecutor(minWorkers,
                maxWorkers,
                0L,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(capacity),
                Thread.ofPlatform().name("outbox-worker-", 0).factory(),
                new ThreadPoolExecutor.AbortPolicy()
        );
    }
}
