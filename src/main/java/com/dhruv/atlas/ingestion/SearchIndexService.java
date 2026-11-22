package com.dhruv.atlas.ingestion;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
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
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static com.dhruv.atlas.utils.Utils.*;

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

    public BulkResponse indexChunks(DiscoveredPage page, List<SearchChunk> chunks, List<SectionChunk> sectionChunks) {
        BulkResponse bulkResponse;

        List<PendingChunk> pendingChunks = new ArrayList<>();

        try {
            bulkResponse = esClient.bulk(bulk -> {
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

                    for (SearchChunk searchChunk : sectionChunk.chunks()) {
                        bulk.operations(operation -> operation
                                .index(index -> index
                                        .index("developer_docs4")
                                        .id(searchChunk.chunkID())
                                        .document(searchChunk)));

                        pendingChunks.add(new PendingChunk(sectionId, searchChunk.chunkID()));
                    }
                }

                return bulk;
            });

            Set<String> failedSections = new HashSet<>();

            if (bulkResponse.errors()) {
                long failureCount = bulkResponse.items().stream()
                        .filter(item -> item.error() != null)
                        .count();

                log.debug("Elasticsearch rejected {} documents in the bulk request. ", failureCount);
                /*throw new DocumentIngestionException(
                        "Elasticsearch rejected " + failureCount + " documents in the bulk request. ");*/
            }

            List<BulkResponseItem> items = bulkResponse.items();

            if (pendingChunks.size() == items.size()) {
                for (int i = 0; i < items.size(); i++) {
                    BulkResponseItem item = items.get(i);
                    PendingChunk pending = pendingChunks.get(i);

                    if (item.error() != null) {
                        log.error(
                                "Failed to index chunk {} belonging to section {}: {}",
                                pending.chunkId(),
                                pending.sectionId(),
                                item.error().reason()
                        );

                        failedSections.add(pending.sectionId());
                    } else {
                        log.debug(
                                "Successfully indexed chunk {} belonging to section {}",
                                pending.chunkId(),
                                pending.sectionId()
                        );
                    }
                }
            }

            for (SectionChunk sectionChunk : sectionChunks) {
                String sectionId = generateSectionId(
                        sectionChunk.sectionUrl(),
                        sectionChunk.sectionPath()
                );

                if (failedSections.contains(sectionId)) {
                    log.warn("Skipping database update for failed section: {}", sectionId);
                    continue;
                }

                persistenceService.markSectionIndexed(sectionId, sectionChunk.contentHash());
            }

            return bulkResponse;
        } catch (IOException | ElasticsearchException e) {
            throw new DocumentIngestionException("Unable to send documents to Elasticsearch. ", e);
        }
    }
}
