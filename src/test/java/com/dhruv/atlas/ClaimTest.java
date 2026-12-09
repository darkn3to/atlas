package com.dhruv.atlas;

import com.dhruv.atlas.entity.Outbox;
import com.dhruv.atlas.repository.OutboxRepository;
import com.dhruv.atlas.service.TransactionOutboxService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
public class ClaimTest {
    @Autowired
    OutboxRepository outboxRepository;

    @Autowired
    TransactionOutboxService transactionOutboxService;

    //@Test
    void test() throws ExecutionException, InterruptedException {
        ExecutorService executorService = Executors.newFixedThreadPool(2);
        Future<Optional<Outbox>> f1 = executorService.submit(new Task());
        Future<Optional<Outbox>> f2 = executorService.submit(new Task());
        //executorService.awaitTermination(1, TimeUnit.MINUTES);
    }

    class Task implements Callable<Optional<Outbox>> {
        @Override
        public Optional<Outbox> call() {
            System.out.println(Thread.currentThread().getName() + " beginning execution. ");
            Optional<Outbox> outbox = transactionOutboxService.claimJob();
            System.out.println(Thread.currentThread().getName() + " and is now" +" exiting execution. ");
            return outbox;
        }
    }

    @Autowired
    PlatformTransactionManager transactionManager;

    //@Test
    void shouldSkipLockedJob() throws Exception {
        TransactionTemplate transactionTemplate =
                new TransactionTemplate(transactionManager);

        CountDownLatch lockAcquired = new CountDownLatch(1);
        CountDownLatch releaseLock = new CountDownLatch(1);

        ExecutorService executor = Executors.newSingleThreadExecutor();

        try {
            // Transaction A
            Future<Long> workerA = executor.submit(() ->
                    transactionTemplate.execute(status -> {

                        Optional<Outbox> jobs =
                                outboxRepository.findPendingJobs(
                                        OffsetDateTime.now(ZoneOffset.UTC),
                                        PageRequest.of(0, 1)
                                );

                        Outbox job = jobs.get();

                        System.out.println(
                                "Worker A locked job: " + job.getId()
                        );

                        // Signal that the row lock has been acquired.
                        lockAcquired.countDown();

                        await(releaseLock);

                        return job.getId();
                    })
            );

            // Wait until A has acquired its lock.
            assertTrue(lockAcquired.await(5, TimeUnit.SECONDS));

            // Transaction B
            Long workerB = transactionTemplate.execute(status -> {

                Optional<Outbox> jobs =
                        outboxRepository.findPendingJobs(
                                OffsetDateTime.now(ZoneOffset.UTC),
                                PageRequest.of(0, 1)
                        );

                if (jobs.isEmpty()) {
                    return null;
                }

                System.out.println(
                        "Worker B claimed job: " + jobs.get().getId()
                );

                return jobs.get().getId();
            });

            // Release A's transaction.
            releaseLock.countDown();

            Long workerAId = workerA.get();

            assertNotNull(workerB);
            assertNotEquals(workerAId, workerB);

        } finally {
            releaseLock.countDown();
            executor.shutdownNow();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

}

