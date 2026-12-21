package com.dhruv.atlas.repository;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch.core.BulkRequest;
import co.elastic.clients.elasticsearch.core.BulkResponse;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.bulk.BulkResponseItem;
import co.elastic.clients.elasticsearch.core.search.Hit;
import co.elastic.clients.json.JsonData;
import com.dhruv.atlas.exception.DocumentIngestionException;
import com.dhruv.atlas.ingestion.model.PendingChunk;
import com.dhruv.atlas.ingestion.model.SearchChunk;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@Slf4j
@Repository
public class ElasticSearchRepository {
    private final ElasticsearchClient esClient;

    private static final int PAGE_SIZE = 1000;

    @Value("${atlas.es-index}")
    private String esIndex;

    public ElasticSearchRepository(ElasticsearchClient esClient) {
        this.esClient = esClient;
    }

    public List<String> findChunkIdsBySectionId(String sectionId) {
        List<String> chunkIds = new ArrayList<>();

        try {
            String pitId = esClient.openPointInTime(p -> p
                    .index(esIndex)
                    .keepAlive(t -> t.time("1m"))
            ).id();

            try {
                List<FieldValue> searchAfter = null;
                while (true) {
                    List<FieldValue> cursor = searchAfter;
                    String currentPitId = pitId;
                    SearchResponse<JsonData> response = esClient.search(s -> {
                        s.size(PAGE_SIZE)
                                .pit(p -> p
                                        .id(currentPitId)
                                        .keepAlive(t -> t.time("1m"))
                                )
                                .query(q -> q
                                        .term(t -> t
                                                .field("sectionId")
                                                .value(sectionId)
                                        )
                                )
                                .sort(sort -> sort
                                        .field(f -> f.field("_shard_doc"))
                                );

                        if (cursor != null) {
                            s.searchAfter(cursor);
                        }

                        return s;
                    }, JsonData.class);

                    if (response.pitId() != null) {
                        pitId = response.pitId();
                    }

                    List<Hit<JsonData>> hits = response.hits().hits();
                    if (hits.isEmpty()) {
                        break;
                    }

                    for (Hit<JsonData> hit : hits) {
                        chunkIds.add(hit.id());
                    }

                    searchAfter = hits.getLast().sort();
                    if (hits.size() < PAGE_SIZE) {
                        break;
                    }
                }
            } finally {
                String finalPitId = pitId;
                esClient.closePointInTime(c -> c.id(finalPitId));
            }

            return chunkIds;
        } catch (IOException e) {
            throw new DocumentIngestionException("ElasticSearch PIT error. ", e);
        }
    }

    public BulkResponse indexChunks(
            List<SearchChunk> pendingInserts,
            Set<String> failedSections
    ) {
        if (pendingInserts == null || pendingInserts.isEmpty()) {
            return null;
        }

        BulkRequest.Builder bulkBuilder = new BulkRequest.Builder();

        for (SearchChunk searchChunk : pendingInserts) {
            String chunkId = searchChunk.chunkId();
            bulkBuilder.operations(operation -> operation
                    .index(index -> index
                            .index(esIndex)
                            .id(chunkId)
                            .document(searchChunk)));
        }

        try {
            BulkResponse bulkResponse = esClient.bulk(bulkBuilder.build());
            List<BulkResponseItem> items = bulkResponse.items();

            if (items.size() != pendingInserts.size()) {
                throw new DocumentIngestionException(
                        "Bulk response count mismatch."
                );
            }

            for (int i = 0; i < items.size(); i++) {
                BulkResponseItem item = items.get(i);

                if (item.error() != null) {
                    SearchChunk chunk = pendingInserts.get(i);
                    failedSections.add(chunk.sectionId());
                    log.error(
                            "Failed to index chunk {} belonging to section {}: {}",
                            chunk.chunkId(),
                            chunk.sectionId(),
                            item.error().reason()
                    );
                }
            }

            return bulkResponse;
        } catch (IOException | ElasticsearchException e) {
            throw new DocumentIngestionException(
                    "Unable to process Elasticsearch indexing.",
                    e
            );
        }
    }

    public BulkResponse deleteChunks(
            @NonNull List<PendingChunk> pendingDeletes,
            Set<String> failedSections
    ) {
        List<PendingChunk> eligibleDeletes = new ArrayList<>();
        BulkRequest.Builder deleteBuilder = new BulkRequest.Builder();

        for (PendingChunk pending : pendingDeletes) {
            if (failedSections.contains(pending.sectionId())) {
                continue;
            }
            deleteBuilder.operations(operation -> operation
                    .delete(delete -> delete
                            .index(esIndex)
                            .id(pending.chunkId())
                    )
            );

            eligibleDeletes.add(pending);
        }

        if (eligibleDeletes.isEmpty()) {
            return null;
        }
        try {
            BulkResponse deleteResponse =
                    esClient.bulk(deleteBuilder.build());
            List<BulkResponseItem> deleteItems = deleteResponse.items();
            if (deleteItems.size() != eligibleDeletes.size()) {
                throw new DocumentIngestionException(
                        "Delete bulk response count mismatch."
                );
            }

            for (int i = 0; i < deleteItems.size(); i++) {
                BulkResponseItem item = deleteItems.get(i);
                if (item.error() != null) {
                    PendingChunk pending = eligibleDeletes.get(i);
                    failedSections.add(pending.sectionId());
                    log.error(
                            "Failed to delete chunk {} belonging to section {}: {}",
                            pending.chunkId(),
                            pending.sectionId(),
                            item.error().reason()
                    );
                }
            }

            return deleteResponse;
        } catch (IOException | ElasticsearchException e) {
            throw new DocumentIngestionException(
                    "Failed to execute Elasticsearch bulk deletion.",
                    e
            );
        }
    }
}
