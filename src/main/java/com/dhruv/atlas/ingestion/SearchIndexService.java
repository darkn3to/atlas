package com.dhruv.atlas.ingestion;

import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch.core.BulkResponse;
import com.dhruv.atlas.entity.DiscoveredPage;
import com.dhruv.atlas.entity.DocumentationSection;
import com.dhruv.atlas.exception.DocumentIngestionException;
import com.dhruv.atlas.ingestion.model.PendingChunk;
import com.dhruv.atlas.ingestion.model.SearchChunk;
import com.dhruv.atlas.ingestion.model.SectionChunk;
import com.dhruv.atlas.repository.ElasticSearchRepository;
import com.dhruv.atlas.service.PersistenceService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

record SectionUpdate(String sectionId, String contentHash) {}

@Slf4j
@Service
public class SearchIndexService {
    private final PersistenceService persistenceService;

    private final ElasticSearchRepository elasticSearchRepository;

    public SearchIndexService(
            PersistenceService persistenceService,
            ElasticSearchRepository elasticSearchRepository
    ) {
        this.persistenceService = persistenceService;
        this.elasticSearchRepository = elasticSearchRepository;
    }

    public boolean indexChunks(DiscoveredPage page, List<SectionChunk> sectionChunks) {
        if (sectionChunks == null || sectionChunks.isEmpty()) {
            return true;
        }

        Set<String> incomingSectionIds = sectionChunks.stream()
                .map(SectionChunk::sectionId)
                .collect(Collectors.toSet());

        Set<String> existingSectionIds =
                new HashSet<>(persistenceService.findSectionIdsByPageId(
                        page.getId())
                );

        existingSectionIds.removeAll(incomingSectionIds);

        List<SearchChunk> pendingInserts = new ArrayList<>();
        List<PendingChunk> pendingDeletes = new ArrayList<>();
        List<SectionUpdate> modifiedSections = new ArrayList<>(sectionChunks.size());

        for (String deletedSectionId : existingSectionIds) {
            List<String> chunkIds = elasticSearchRepository
                    .findChunkIdsBySectionId(deletedSectionId);

            for (String chunkId : chunkIds) {
                pendingDeletes.add(
                        new PendingChunk(deletedSectionId, chunkId)
                );
            }
        }

        for (SectionChunk sectionChunk : sectionChunks) {
            DocumentationSection documentationSection =
                    persistenceService.registerDocumentationSection(
                            sectionChunk.sectionId(),
                            page,
                            sectionChunk.sectionPath().getLast(),
                            sectionChunk.sectionUrl()
                    );

            if (Objects.equals(
                    sectionChunk.contentHash(),
                    documentationSection.getContentHash())
            ) {
                log.debug("Skipping unchanged section: {}",
                        sectionChunk.sectionPath().getLast());

                continue;
            }

            log.debug("Processing section: {} from page: {}",
                    sectionChunk.sectionPath().getLast(), page.getUrl());

            modifiedSections.add(new SectionUpdate(sectionChunk.sectionId(), sectionChunk.contentHash()));

            Set<String> oldChunkIds = new HashSet<>(elasticSearchRepository
                    .findChunkIdsBySectionId(sectionChunk.sectionId()));

            Set<String> newChunkIds = sectionChunk.chunks()
                    .stream()
                    .map(SearchChunk::chunkId)
                    .collect(Collectors.toSet());

            Set<String> toIndex = new HashSet<>(newChunkIds);
            toIndex.removeAll(oldChunkIds);

            Set<String> toDelete = new HashSet<>(oldChunkIds);
            toDelete.removeAll(newChunkIds);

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
            Set<String> failedSections = new HashSet<>();

            BulkResponse insertResponse = !pendingInserts.isEmpty()
                    ? elasticSearchRepository.indexChunks(pendingInserts, failedSections)
                    : null;

            BulkResponse deleteResponse = !pendingDeletes.isEmpty()
                    ? elasticSearchRepository.deleteChunks(pendingDeletes, failedSections)
                    : null;

            List<String> successfullyDeletedSectionIds = existingSectionIds.stream()
                    .filter(sectionId -> !failedSections.contains(sectionId))
                    .toList();

            if (!successfullyDeletedSectionIds.isEmpty()) {
                persistenceService.deleteSectionsByIds(successfullyDeletedSectionIds);
            }

            for (SectionUpdate update : modifiedSections) {
                if (failedSections.contains(update.sectionId())) {
                    log.warn(
                            "Skipping database update for failed section: {}",
                            update.sectionId()
                    );
                    continue;
                }

                persistenceService.markSectionIndexed(
                        update.sectionId(),
                        update.contentHash()
                );
            }

            boolean hasInsertErrors = insertResponse != null && insertResponse.errors();
            boolean hasDeleteErrors = deleteResponse != null && deleteResponse.errors();

            boolean hasErrors = hasInsertErrors || hasDeleteErrors || !failedSections.isEmpty();
            return !hasErrors;
        } catch (ElasticsearchException e) {
            throw new DocumentIngestionException(
                    "Unable to process Elasticsearch indexing/deletion.",
                    e
            );
        }
    }
}
