package com.dhruv.atlas.ingestion;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch.core.BulkRequest;
import co.elastic.clients.elasticsearch.core.BulkResponse;
import co.elastic.clients.elasticsearch.core.bulk.BulkResponseItem;
import com.dhruv.atlas.entity.DiscoveredPage;
import com.dhruv.atlas.entity.DocumentationSection;
import com.dhruv.atlas.exception.DocumentIngestionException;
import com.dhruv.atlas.ingestion.model.PendingChunk;
import com.dhruv.atlas.ingestion.model.SearchChunk;
import com.dhruv.atlas.ingestion.model.SectionChunk;
import com.dhruv.atlas.service.PersistenceService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.*;

import static com.dhruv.atlas.utils.Utils.*;

record SectionUpdate(String sectionId, String contentHash) {}

@Slf4j
@Service
public class SearchIndexService {
    private final ElasticsearchClient esClient;

    private final PersistenceService persistenceService;

    public SearchIndexService(
            ElasticsearchClient elasticsearchClient,
            PersistenceService persistenceService
    ) {
        this.esClient = elasticsearchClient;
        this.persistenceService = persistenceService;
    }

    public BulkResponse indexChunks(DiscoveredPage page, List<SectionChunk> sectionChunks) {
        if (sectionChunks == null || sectionChunks.isEmpty()) {
            return null;
        }

        List<PendingChunk> pendingChunks = new ArrayList<>();

        List<SectionUpdate> modifiedSections = new ArrayList<>(sectionChunks.size());

        BulkRequest.Builder bulkBuilder = new BulkRequest.Builder();

        for (SectionChunk sectionChunk : sectionChunks) {
            String sectionId = generateSectionId(
                    sectionChunk.sectionUrl(),
                    sectionChunk.sectionPath()
            );

            DocumentationSection documentationSection =
                    persistenceService.registerDocumentationSection(
                            sectionId,
                            page,
                            sectionChunk.sectionPath().getLast(),
                            sectionChunk.sectionUrl()
                    );

            if (sectionChunk.contentHash()
                    .equals(documentationSection.getContentHash())) {
                log.debug("Skipping unchanged section: {}",
                        sectionChunk.sectionPath().getLast());

                continue;
            }

            log.debug("Processing section: {} from page: {}",
                    sectionChunk.sectionPath().getLast(), page.getUrl());

            modifiedSections.add(new SectionUpdate(sectionId, sectionChunk.contentHash()));

            for (SearchChunk searchChunk : sectionChunk.chunks()) {
                bulkBuilder.operations(operation -> operation
                        .index(index -> index
                                .index("developer_docs4")
                                .id(searchChunk.chunkID())
                                .document(searchChunk)));

                pendingChunks.add(new PendingChunk(sectionId, searchChunk.chunkID()));
            }
        }

        if (pendingChunks.isEmpty()) {
            return null;
        }

        try {
            BulkResponse bulkResponse = esClient.bulk(bulkBuilder.build());
            List<BulkResponseItem> items = bulkResponse.items();
            Set<String> failedSections = Collections.emptySet();

            if (bulkResponse.errors()) {
                failedSections = new HashSet<>(modifiedSections.size());
                int failureCount = 0;
                int itemCount = items.size();

                for (int i = 0; i < itemCount; i++) {
                    BulkResponseItem item = items.get(i);
                    if (item.error() != null) {
                        failureCount++;
                        PendingChunk pending = pendingChunks.get(i);
                        failedSections.add(pending.sectionId());
                        log.error(
                                "Failed to index chunk {} belonging to section {}: {}",
                                pending.chunkId(),
                                pending.sectionId(),
                                item.error().reason()
                        );
                    }
                }

                log.debug("Elasticsearch rejected {} documents in the bulk request.", failureCount);
            }

            for (SectionUpdate update : modifiedSections) {
                if (failedSections.contains(update.sectionId())) {
                    log.warn("Skipping database update for failed section: {}", update.sectionId());
                    continue;
                }
                persistenceService.markSectionIndexed(update.sectionId(), update.contentHash());
            }

            return bulkResponse;
        } catch (IOException | ElasticsearchException e) {
            throw new DocumentIngestionException("Unable to send documents to Elasticsearch.", e);
        }
    }
}
