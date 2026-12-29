package com.dhruv.atlas.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;

@Component
@Slf4j
public class OutboxDispatcher {
    private final ThreadPoolExecutor executor;

    private final TransactionOutboxWorkerService worker;

    public OutboxDispatcher(
            @Qualifier("outboxWorkerExecutor") ThreadPoolExecutor executor,
            TransactionOutboxWorkerService worker
    ) {
        this.executor = executor;
        this.worker = worker;
    }

    @Scheduled(fixedDelayString = "${atlas.outbox.poll-delay-ms:1000}")
    public void dispatch() {
        int availableSlots = executor.getMaximumPoolSize() - executor.getActiveCount();
        for (int i = 0; i < availableSlots; i++) {
            try {
                executor.execute(this::drainUntilEmpty);
            } catch (RejectedExecutionException e) {
                break;
            }
        }
    }

    private void drainUntilEmpty() {
        while (!Thread.currentThread().isInterrupted()) {
            try {
                if (!worker.processNextJob()) {
                    break;
                }
            } catch (Exception e) {
                log.error("Unexpected error while draining outbox", e);
                break;
            }
        }
    }
}