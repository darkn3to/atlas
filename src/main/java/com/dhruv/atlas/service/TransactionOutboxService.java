package com.dhruv.atlas.service;

import com.dhruv.atlas.entity.*;
import com.dhruv.atlas.ingestion.model.SectionUpdate;
import com.dhruv.atlas.ingestion.model.PendingChunk;
import com.dhruv.atlas.ingestion.model.SearchChunk;
import com.dhruv.atlas.repository.DiscoveredPageRepository;
import com.dhruv.atlas.repository.OutboxRepository;
import com.dhruv.atlas.repository.PendingChunkOperationRepository;
import com.dhruv.atlas.repository.PendingSectionOperationRepository;
import org.springframework.scheduling.annotation.Scheduled;
import tools.jackson.databind.ObjectMapper;
import jakarta.transaction.Transactional;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

@Slf4j
@Service
public class TransactionOutboxService {
    private final int RECOVER_JOBS_AFTER = 1;

    private final OutboxRepository outboxRepository;

    private final ObjectMapper mapper;

    private final PendingChunkOperationRepository pendingChunkOperationRepository;

    private final PendingSectionOperationRepository pendingSectionOperationRepository;

    private final DiscoveredPageRepository discoveredPageRepository;

    public TransactionOutboxService(
            OutboxRepository outboxRepository,
            PendingSectionOperationRepository pendingSectionOperationRepository,
            PendingChunkOperationRepository pendingChunkOperationRepository,
            ObjectMapper mapper,
            DiscoveredPageRepository discoveredPageRepository
    ) {
        this.outboxRepository = outboxRepository;
        this.pendingChunkOperationRepository = pendingChunkOperationRepository;
        this.pendingSectionOperationRepository = pendingSectionOperationRepository;
        this.mapper = mapper;
        this.discoveredPageRepository = discoveredPageRepository;
    }

    @Transactional
    public void deleteCompleted(Long jobId, UUID claimToken) {
        Objects.requireNonNull(jobId, "jobId must not be null");
        Objects.requireNonNull(claimToken, "claimToken must not be null");

        int deletedRows = outboxRepository.deleteCompleted(
                jobId,
                claimToken
        );

        if (deletedRows != 1) {
            throw new IllegalStateException(
                    "Unable to delete outbox job. Job may no longer be owned by this worker: "
                            + jobId
            );
        }
    }

    @Transactional
    public Optional<Outbox> claimJob() {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        Optional<Outbox> pendingJob = outboxRepository.findPendingJobs(now, PageRequest.of(0, 1));

        if (pendingJob.isEmpty()) {
            log.debug("{} found no jobs. ", Thread.currentThread().getName());
            return Optional.empty();
        }

        Outbox job = pendingJob.get();
        job.setStatus("PROCESSING");
        job.setLockedAt(now);
        job.setClaimToken(UUID.randomUUID());

        return Optional.of(job);
    }

    @Transactional
    public void createOutboxEvent(
            @NonNull DiscoveredPage page,
            String eventType,
            List<SearchChunk> pendingInserts,
            List<PendingChunk> pendingDeletes,
            @NonNull List<SectionUpdate> sectionUpdates,
            String targetContentHash
    ) {
        DiscoveredPage lockedPage =
                discoveredPageRepository.findByIdForUpdate(page.getId())
                        .orElseThrow(() ->
                                new IllegalStateException("Page not found")
                        );

        Outbox outboxEvent;

        Optional<Outbox> existing =
                outboxRepository.findPendingJobForUpdate(lockedPage.getId());

        if (existing.isPresent()) {
            outboxEvent = existing.get();

            pendingChunkOperationRepository.deleteByOutbox_Id(
                    outboxEvent.getId()
            );

            int deletedRows =
                    pendingSectionOperationRepository.deleteByOutbox_Id(
                            outboxEvent.getId()
                    );

            log.info(
                    "Deleted {} pending section operations for outbox {}",
                    deletedRows,
                    outboxEvent.getId()
            );

            pendingChunkOperationRepository.flush();
            pendingSectionOperationRepository.flush();

            outboxEvent.setEventType(eventType);
            outboxEvent.setTargetContentHash(targetContentHash);
        } else {
            outboxEvent = new Outbox();
            outboxEvent.setDiscoveredPage(lockedPage);
            outboxEvent.setEventType(eventType);
            outboxEvent.setTargetContentHash(targetContentHash);

            outboxEvent = outboxRepository.save(outboxEvent);
        }

        List<PendingSectionOperation> sectionOperations = new ArrayList<>();

        for (SectionUpdate su : sectionUpdates) {
            PendingSectionOperation operation = new PendingSectionOperation();
            operation.setSection(su.sectionId());
            operation.setOperationType(su.operationType());
            operation.setOutbox(outboxEvent);
            operation.setHeading(su.heading());
            operation.setContentHash(su.contentHash());
            operation.setSectionUrl(su.sectionUrl());

            sectionOperations.add(operation);
        }

        pendingSectionOperationRepository.saveAll(sectionOperations);

        List<PendingChunkOperation> chunkOperations = new ArrayList<>();
        for (SearchChunk sc : pendingInserts) {
            PendingChunkOperation operation = new PendingChunkOperation();
            operation.setSectionId(sc.sectionId());
            operation.setOutbox(outboxEvent);
            operation.setChunkId(sc.chunkId());
            operation.setOperationType("INDEX");
            operation.setPayload(mapper.valueToTree(sc));

            chunkOperations.add(operation);
        }

        for (PendingChunk pc : pendingDeletes) {
            PendingChunkOperation operation = new PendingChunkOperation();
            operation.setOperationType("DELETE");
            operation.setSectionId(pc.sectionId());
            operation.setChunkId(pc.chunkId());
            operation.setOutbox(outboxEvent);

            chunkOperations.add(operation);
        }

        Set<String> sectionIds = sectionOperations.stream()
                .map(PendingSectionOperation::getSection)
                .collect(Collectors.toSet());

        for (PendingChunkOperation operation : chunkOperations) {
            if (!sectionIds.contains(operation.getSectionId())) {
                throw new IllegalStateException(
                        "Missing section operation for chunk: "
                                + operation.getChunkId()
                                + ", section: "
                                + operation.getSectionId()
                );
            }
        }

        pendingChunkOperationRepository.saveAll(chunkOperations);
    }

    @Transactional
    public void scheduleRetry(Long jobId, UUID claimToken) {
       Optional<Outbox> outboxEvent = outboxRepository.findById(jobId);
       if (outboxEvent.isPresent()) {
           if (Objects.equals(outboxEvent.get().getClaimToken(), claimToken)
                   && Objects.equals(outboxEvent.get().getStatus(), "PROCESSING")) {
               Outbox event = outboxEvent.get();

               int retries = event.getFailureRetries();
               long baseDelaySeconds = 5;
               long maxDelaySeconds = 300;
               long backoffSeconds = Math.min(
                       baseDelaySeconds * (1L << Math.min(retries, 6)),
                       maxDelaySeconds
               );

               event.setAvailableAt(
                       OffsetDateTime.now(ZoneOffset.UTC).plusSeconds(backoffSeconds)
               );
               event.setFailureRetries(retries + 1);
               event.setStatus("PENDING");
               event.setLockedAt(null);
               event.setClaimToken(null);
           }
       }
    }

    public List<PendingChunkOperation> findChunkOperationsByOutbox_Id(Long outboxId) {
        return pendingChunkOperationRepository.findByOutbox_Id(outboxId);
    }

    public List<PendingSectionOperation> findSectionOperationsByOutbox_Id(Long outboxId) {
        return pendingSectionOperationRepository.findByOutbox_Id(outboxId);
    }

    @Transactional
    @Scheduled(fixedDelay = 1, timeUnit = TimeUnit.MINUTES)
    public void recoverStaleJobs() {
        try {
            OffsetDateTime staleThreshold = OffsetDateTime
                    .now(ZoneOffset.UTC)
                    .minusMinutes(RECOVER_JOBS_AFTER);
            log.info(
                    "{} stale jobs recovered.",
                    outboxRepository.recoverJobs(
                            staleThreshold,
                            OffsetDateTime.now(ZoneOffset.UTC)
                    )
            );
        } catch (Exception e) {
            log.error("Failed recovering stale outbox jobs. The scheduler will continue.", e);
        }
    }
}
