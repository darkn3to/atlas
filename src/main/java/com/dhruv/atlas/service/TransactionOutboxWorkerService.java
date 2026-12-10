package com.dhruv.atlas.service;

import com.dhruv.atlas.entity.Outbox;
import com.dhruv.atlas.entity.PendingChunkOperation;
import com.dhruv.atlas.entity.PendingSectionOperation;
import com.dhruv.atlas.ingestion.model.PendingChunk;
import com.dhruv.atlas.ingestion.model.SearchChunk;
import com.dhruv.atlas.repository.ElasticSearchRepository;
import jakarta.transaction.Transactional;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.util.*;

@Slf4j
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

    public void processNextJob(){
        Optional<Outbox> optionalJob;
        try {
            optionalJob = transactionOutboxService.claimJob();
        } catch (Exception e) {
            log.error("Failed to claim an outbox job. The worker will continue on its next run.", e);
            return;
        }

        if (optionalJob.isEmpty()) {
            return;
        }

        Outbox job = optionalJob.get();
        try {
            processJob(job);
        } catch (Exception e) {
            log.error("Failed processing outbox job {}. Scheduling a retry.", job.getId(), e);
            try {
                transactionOutboxService.scheduleRetry(job.getId(), job.getClaimToken());
            } catch (Exception retryException) {
                log.error("Failed scheduling a retry for outbox job {}.", job.getId(), retryException);
            }
        }
    }

    private void processJob(Outbox job) {
        List<PendingSectionOperation> sectionOperations =
                transactionOutboxService.findSectionOperationsByOutbox_Id(job.getId());
        List<PendingChunkOperation> chunkOperations =
                transactionOutboxService.findChunkOperationsByOutbox_Id(job.getId());

        Set<String> failedSections = new HashSet<>();
        List<SearchChunk> pendingInserts = new ArrayList<>();
        List<PendingChunk> pendingDeletes = new ArrayList<>();

        for (PendingChunkOperation operation : chunkOperations) {
            if (Objects.equals(operation.getOperationType(), "INDEX")) {
                SearchChunk searchChunk =
                        objectMapper.treeToValue(operation.getPayload(), SearchChunk.class);
                pendingInserts.add(searchChunk);
            } else if (Objects.equals(operation.getOperationType(), "DELETE")) {
                pendingDeletes.add(
                        new PendingChunk(operation.getSectionId(), operation.getChunkId())
                );
            }
        }

        elasticSearchRepository.indexChunks(pendingInserts, failedSections);
        elasticSearchRepository.deleteChunks(pendingDeletes, failedSections);

        if (!failedSections.isEmpty()) {
            throw new IllegalStateException(
                    "Elasticsearch operations failed for sections: " + failedSections
            );
        }

        CompleteJob complete = new CompleteJob();
        complete.completeJob(job, sectionOperations);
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

