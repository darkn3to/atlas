package com.dhruv.atlas.ingestion;

import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import com.dhruv.atlas.entity.DiscoveredPage;
import com.dhruv.atlas.entity.DocumentationSection;
import com.dhruv.atlas.entity.PendingSectionOperation;
import com.dhruv.atlas.exception.DocumentIngestionException;
import com.dhruv.atlas.ingestion.model.PendingChunk;
import com.dhruv.atlas.ingestion.model.SearchChunk;
import com.dhruv.atlas.ingestion.model.SectionChunk;
import com.dhruv.atlas.ingestion.model.SectionUpdate;
import com.dhruv.atlas.repository.ElasticSearchRepository;
import com.dhruv.atlas.repository.PendingSectionOperationRepository;
import com.dhruv.atlas.service.PersistenceService;
import com.dhruv.atlas.service.TransactionOutboxService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Service
public class SearchIndexService {
    private final PersistenceService persistenceService;

    private final ElasticSearchRepository elasticSearchRepository;

    private final TransactionOutboxService transactionOutboxService;

    private final PendingSectionOperationRepository pendingSectionOperationRepository;

    public SearchIndexService(
            PersistenceService persistenceService,
            ElasticSearchRepository elasticSearchRepository,
            TransactionOutboxService transactionOutboxService, PendingSectionOperationRepository pendingSectionOperationRepository
    ) {
        this.persistenceService = persistenceService;
        this.elasticSearchRepository = elasticSearchRepository;
        this.transactionOutboxService = transactionOutboxService;
        this.pendingSectionOperationRepository = pendingSectionOperationRepository;
    }

    public void indexChunks(
            DiscoveredPage page,
            List<SectionChunk> sectionChunks,
            String targetContentHash
    ) {
        if (sectionChunks == null) {
            return;
        }

        Set<String> incomingSectionIds = sectionChunks.stream()
                .map(SectionChunk::sectionId)
                .collect(Collectors.toSet());

        Set<String> indexedSectionIds = new HashSet<>(
                persistenceService.findSectionIdsByPageId(page.getId())
        );

        Set<String> pendingSectionIds =
                pendingSectionOperationRepository.findPendingUpsertSectionIds(page.getId());

        Set<String> existingSectionIds = new HashSet<>(indexedSectionIds);
        existingSectionIds.addAll(pendingSectionIds);

        existingSectionIds.removeAll(incomingSectionIds);

        List<SearchChunk> pendingInserts = new ArrayList<>();
        List<PendingChunk> pendingDeletes = new ArrayList<>();
        List<SectionUpdate> sectionUpdates = new ArrayList<>(
                existingSectionIds.size() + sectionChunks.size()
        );

        for (String deletedSectionId : existingSectionIds) {
            if (indexedSectionIds.contains(deletedSectionId)) {
                sectionUpdates.add(
                        new SectionUpdate(
                                deletedSectionId,
                                "DELETE",
                                null,
                                null,
                                null
                        )
                );

                List<String> chunkIds = elasticSearchRepository
                        .findChunkIdsBySectionId(deletedSectionId);

                for (String chunkId : chunkIds) {
                    pendingDeletes.add(
                            new PendingChunk(deletedSectionId, chunkId)
                    );
                }
            }
        }

        for (SectionChunk sectionChunk : sectionChunks) {
            String sectionId = sectionChunk.sectionId();
            String incomingHash = sectionChunk.contentHash();

            Optional<PendingSectionOperation> pendingOperation =
                    pendingSectionOperationRepository.findPendingOperation(
                            page.getId(), sectionId
                    );

            boolean needsUpsert;

            if (pendingOperation.isPresent()) {
                PendingSectionOperation pending = pendingOperation.get();
                if ("DELETE".equals(pending.getOperationType())) {
                    needsUpsert = true;
                } else {
                    needsUpsert = !incomingHash.equals(pending.getContentHash());
                }
            } else {
                Optional<DocumentationSection> existingSection =
                        persistenceService.findDocumentationSection(
                                sectionId
                        );

                needsUpsert = existingSection.isEmpty()
                        || !incomingHash.equals(
                        existingSection.get().getContentHash()
                );
            }

            Set<String> oldChunkIds = new HashSet<>(elasticSearchRepository
                    .findChunkIdsBySectionId(sectionChunk.sectionId()));

            Set<String> newChunkIds = sectionChunk.chunks()
                    .stream()
                    .map(SearchChunk::chunkId)
                    .collect(Collectors.toSet());

            Set<String> toIndex = new HashSet<>(newChunkIds);
            if (!needsUpsert) {
                toIndex.removeAll(oldChunkIds);
            }

            Set<String> toDelete = new HashSet<>(oldChunkIds);
            toDelete.removeAll(newChunkIds);

            boolean hasChunkChanges =
                    !toIndex.isEmpty() || !toDelete.isEmpty();

            if (needsUpsert || hasChunkChanges) {
                sectionUpdates.add(
                        new SectionUpdate(
                                sectionId,
                                "UPSERT",
                                sectionChunk.heading(),
                                sectionChunk.sectionUrl(),
                                incomingHash
                        )
                );
            }

            for (String chunkId : toDelete) {
                pendingDeletes.add(
                        new PendingChunk(sectionChunk.sectionId(), chunkId)
                );
            }

            for (SearchChunk searchChunk : sectionChunk.chunks()) {
                if (!toIndex.contains(searchChunk.chunkId())) {
                    continue;
                }

                pendingInserts.add(searchChunk);
            }
        }

        try {
            if (!pendingInserts.isEmpty() || !pendingDeletes.isEmpty() || !sectionUpdates.isEmpty()) {
                transactionOutboxService.createOutboxEvent(
                        page,
                        "REINDEX_PAGE",
                        pendingInserts,
                        pendingDeletes,
                        sectionUpdates,
                        targetContentHash
                );
            }
        } catch (ElasticsearchException e) {
            throw new DocumentIngestionException(
                    "Unable to process Elasticsearch indexing/deletion.",
                    e
            );
        }
    }
}
