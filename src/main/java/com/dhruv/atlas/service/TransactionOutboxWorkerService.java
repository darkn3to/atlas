package com.dhruv.atlas.service;

import com.dhruv.atlas.entity.Outbox;
import com.dhruv.atlas.entity.PendingChunkOperation;
import com.dhruv.atlas.entity.PendingSectionOperation;
import com.dhruv.atlas.exception.DocumentIngestionException;
import com.dhruv.atlas.ingestion.model.PendingChunk;
import com.dhruv.atlas.ingestion.model.SearchChunk;
import com.dhruv.atlas.repository.ElasticSearchRepository;
import jakarta.transaction.Transactional;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.util.*;
import java.util.concurrent.CountDownLatch;

@Service
public class TransactionOutboxWorkerService{
    private final TransactionOutboxService transactionOutboxService;

    private final ElasticSearchRepository elasticSearchRepository;

    private final PersistenceService persistenceService;

    private final ObjectMapper objectMapper;

    public TransactionOutboxWorkerService(TransactionOutboxService transactionOutboxService, ElasticSearchRepository elasticSearchRepository, PersistenceService persistenceService, ObjectMapper objectMapper) {
        this.transactionOutboxService = transactionOutboxService;
        this.elasticSearchRepository = elasticSearchRepository;
        this.persistenceService = persistenceService;
        this.objectMapper = objectMapper;
    }

    public boolean processNextJob(){
        Optional<Outbox> optionalJob = transactionOutboxService.claimJob();

        if (optionalJob.isEmpty()) {
            return false;
        }
/*

        if (flag) {
            l1.countDown();
            l2.await();
            return;
        }
*/

        Outbox job = optionalJob.get();

        List<PendingSectionOperation> sectionOperations =
                transactionOutboxService.findSectionOperationsByOutbox_Id(job.getId());
        List<PendingChunkOperation> chunkOperations =
                transactionOutboxService.findChunkOperationsByOutbox_Id(job.getId());

        Set<String> failedSections = new HashSet<>();
        List<SearchChunk> pendingInserts = new ArrayList<>();
        List<PendingChunk> pendingDeletes = new ArrayList<>();

        for (PendingChunkOperation operation : chunkOperations) {
            if (Objects.equals(operation.getOperationType(), "INDEX")) {
                SearchChunk searchChunk = objectMapper.treeToValue(operation.getPayload(), SearchChunk.class);
                pendingInserts.add(searchChunk);
            }
            else if (Objects.equals(operation.getOperationType(), "DELETE")) {
                pendingDeletes.add(new PendingChunk(operation.getSectionId(), operation.getChunkId()));
            }
        }

        try {
            elasticSearchRepository.indexChunks(
                    pendingInserts, failedSections
            );
            elasticSearchRepository.deleteChunks(
                    pendingDeletes, failedSections
            );
        } catch (DocumentIngestionException e) {
            transactionOutboxService.scheduleRetry(job.getId(), job.getClaimToken());
            return false;
        }

        if (!failedSections.isEmpty()) {
            transactionOutboxService.scheduleRetry(job.getId(), job.getClaimToken());
            return false;
        }

        CompleteJob complete = new CompleteJob();
        complete.completeJob(job, sectionOperations);

        return true;
    }

    class CompleteJob {
        @Transactional
        public void completeJob(
                Outbox job,
                @NonNull List<PendingSectionOperation> sectionOperations
        ) {
            for (PendingSectionOperation operation : sectionOperations) {
                if (Objects.equals(operation.getOperationType(), "UPSERT")) {
                    persistenceService.indexChunk(
                            operation.getSection(),
                            job.getDiscoveredPage(),
                            operation.getHeading(),
                            operation.getSectionUrl(),
                            operation.getContentHash()
                    );
                } else if (Objects.equals(operation.getOperationType(), "DELETE")) {
                    persistenceService.deleteSectionsByIds(
                            List.of(operation.getSection())
                    );
                }
            }

            persistenceService.markPageIndexed(
                    job.getDiscoveredPage().getId(),
                    job.getTargetContentHash()
            );

            transactionOutboxService.deleteCompleted(
                    job.getId(),
                    job.getClaimToken()
            );
        }
    }
}

