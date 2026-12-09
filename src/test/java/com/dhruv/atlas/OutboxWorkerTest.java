/*
package com.dhruv.atlas;

import com.dhruv.atlas.entity.Outbox;
import com.dhruv.atlas.entity.PendingChunkOperation;
import com.dhruv.atlas.exception.DocumentIngestionException;
import com.dhruv.atlas.ingestion.model.PendingChunk;
import com.dhruv.atlas.ingestion.model.SearchChunk;
import com.dhruv.atlas.repository.ElasticSearchRepository;
import com.dhruv.atlas.service.TransactionOutboxService;
import com.dhruv.atlas.service.TransactionOutboxWorkerService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.JsonNode;

import java.util.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Assertions;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.util.AssertionErrors.assertFalse;

@ExtendWith(MockitoExtension.class)
public class OutboxWorkerTest {

    @Mock
    private TransactionOutboxService transactionOutboxService;

    @Mock
    private ElasticSearchRepository elasticSearchRepository;

    @InjectMocks
    private TransactionOutboxWorkerService outboxWorker;

    // Unit tests go here
    private PendingChunkOperation createChunkOperation(
            Outbox job,
            String sectionId,
            String chunkId,
            String operationType,
            JsonNode payload
    ) {
        PendingChunkOperation operation = new PendingChunkOperation();
        operation.setOutbox(job);
        operation.setSectionId(sectionId);
        operation.setChunkId(chunkId);
        operation.setOperationType(operationType);
        operation.setPayload(payload);
        return operation;
    }
    */
/*@Test
    void processNextJob_shouldScheduleRetry_whenIndexingFails() {
        Long jobId = 1L;
        UUID claimToken = UUID.randomUUID();

        Outbox job = new Outbox();
        job.setId(jobId);
        job.setClaimToken(claimToken);
        job.setStatus("PROCESSING");

        JsonMapper mapper = JsonMapper.builder().build();

        PendingChunkOperation indexA = createChunkOperation(
                job, "section-A", "new-chunk-A", "INDEX",
                mapper.valueToTree(Map.of("content", "new content A"))
        );

        PendingChunkOperation indexB = createChunkOperation(
                job, "section-B", "new-chunk-B", "INDEX",
                mapper.valueToTree(Map.of("content", "new content B"))
        );

        PendingChunkOperation deleteA = createChunkOperation(
                job, "section-A", "old-chunk-A", "DELETE", null
        );

        PendingChunkOperation deleteB = createChunkOperation(
                job, "section-B", "old-chunk-B", "DELETE", null
        );

        when(transactionOutboxService.claimJob())
                .thenReturn(Optional.of(job));

        when(transactionOutboxService.findSectionOperationsByOutbox_Id(jobId))
                .thenReturn(Collections.emptyList());

        when(transactionOutboxService.findChunkOperationsByOutbox_Id(jobId))
                .thenReturn(List.of(indexA, indexB, deleteA, deleteB));

        // Simulate indexing failure for section-A only.
        doAnswer(invocation -> {
            Set<String> failedSections = invocation.getArgument(2);
            failedSections.add("section-A");
            return null;
        }).when(elasticSearchRepository)
                .indexChunks(anyList(), anySet());

        outboxWorker.processNextJob();

        // Verify both new chunks were sent for indexing.
        verify(elasticSearchRepository).indexChunks(
                argThat(chunks ->
                        chunks.size() == 2 &&
                                chunks.contains(new PendingChunk("section-A", "new-chunk-A")) &&
                                chunks.contains(new PendingChunk("section-B", "new-chunk-B"))
                ),
                anyList(),
                anySet()
        );

        // Capture the failed sections and old chunks passed to deletion.
        ArgumentCaptor<List<PendingChunk>> deletesCaptor =
                ArgumentCaptor.forClass(List.class);

        ArgumentCaptor<Set<String>> failedSectionsCaptor =
                ArgumentCaptor.forClass(Set.class);

        verify(elasticSearchRepository).deleteChunks(
                deletesCaptor.capture(),
                failedSectionsCaptor.capture()
        );

        // The worker must pass both old chunks and identify section-A as failed.
        assertEquals(
                List.of(
                        new PendingChunk("section-A", "old-chunk-A"),
                        new PendingChunk("section-B", "old-chunk-B")
                ),
                deletesCaptor.getValue()
        );

        assertTrue(failedSectionsCaptor.getValue().contains("section-A"));
        assertFalse(failedSectionsCaptor.getValue().contains("section-B"));

        // Failed processing must schedule a retry, not complete the job.
        verify(transactionOutboxService).scheduleRetry(jobId, claimToken);

        verify(transactionOutboxService, never())
                .markCompleted(anyLong(), any(UUID.class), anyInt());
    }*//*

    //@Test
    void processNextJob_shouldMarkJobCompleted_whenAllOperationsSucceed() {

        // Arrange
        Long jobId = 1L;
        UUID claimToken = UUID.randomUUID();
        int a = 0;

        Outbox job = new Outbox();
        job.setId(jobId);
        job.setClaimToken(claimToken);
        job.setStatus("PROCESSING");

        when(transactionOutboxService.claimJob())
                .thenReturn(Optional.of(job));

        when(transactionOutboxService
                .findSectionOperationsByOutbox_Id(jobId))
                .thenReturn(Collections.emptyList());

        when(transactionOutboxService
                .findChunkOperationsByOutbox_Id(jobId))
                .thenReturn(Collections.emptyList());

        // Act
        outboxWorker.processNextJob();

        // Assert
        verify(elasticSearchRepository).indexChunks(
                eq(Collections.<SearchChunk>emptyList()),
                anySet()
        );

        verify(elasticSearchRepository).deleteChunks(
                eq(Collections.<PendingChunk>emptyList()),
                anySet()
        );

        verify(transactionOutboxService)
                .markCompleted(jobId, claimToken);

        verify(transactionOutboxService, never())
                .scheduleRetry(anyLong(), any(UUID.class));
    }

    @Test
    void processNextJob_shouldScheduleRetry_whenUnexpectedExceptionOccurs() {
        // Arrange
        Long jobId = 1L;
        UUID claimToken = UUID.randomUUID();

        Outbox job = new Outbox();
        job.setId(jobId);
        job.setClaimToken(claimToken);
        job.setStatus("PROCESSING");

        when(transactionOutboxService.claimJob())
                .thenReturn(Optional.of(job));

        when(transactionOutboxService.findSectionOperationsByOutbox_Id(jobId))
                .thenReturn(Collections.emptyList());

        when(transactionOutboxService.findChunkOperationsByOutbox_Id(jobId))
                .thenReturn(Collections.emptyList());

        doThrow(new DocumentIngestionException("Elasticsearch unavailable"))
                .when(elasticSearchRepository)
                .indexChunks(anyList(), anySet());

        // Act
        outboxWorker.processNextJob();

        // Assert
        verify(elasticSearchRepository).indexChunks(
                anyList(),
                anySet()
        );

        verify(transactionOutboxService)
                .scheduleRetry(jobId, claimToken);

        verify(transactionOutboxService, never())
                .markCompleted(anyLong(), any(UUID.class));
    }

    @Test
    void processNextJob_shouldDoNothing_whenNoPendingJobExists() {
        // Arrange
        when(transactionOutboxService.claimJob())
                .thenReturn(Optional.empty());

        // Act
        outboxWorker.processNextJob();

        // Assert
        verify(transactionOutboxService).claimJob();

        verify(transactionOutboxService, never())
                .findSectionOperationsByOutbox_Id(anyLong());

        verify(transactionOutboxService, never())
                .findChunkOperationsByOutbox_Id(anyLong());

        verifyNoInteractions(elasticSearchRepository);

        verify(transactionOutboxService, never())
                .scheduleRetry(anyLong(), any(UUID.class));

        verify(transactionOutboxService, never())
                .markCompleted(anyLong(), any(UUID.class));
    }
}*/
