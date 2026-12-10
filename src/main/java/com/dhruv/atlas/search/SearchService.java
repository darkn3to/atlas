package com.dhruv.atlas.search;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.query_dsl.Operator;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import com.dhruv.atlas.dto.SearchApiResponse;
import com.dhruv.atlas.dto.SearchResult;
import com.dhruv.atlas.exception.SearchServiceException;
import com.dhruv.atlas.ingestion.model.SearchChunk;
import com.dhruv.atlas.ingestion.embeddings.EmbeddingService;
import com.dhruv.atlas.ingestion.parser.DocumentationHtmlParserService;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Service;

import java.util.*;

@Service
public class SearchService {
    private final int RRF_K = 60;

    private final ElasticsearchClient esClient;

    private final EmbeddingService embeddingService;

    public SearchService(ElasticsearchClient client, EmbeddingService embeddingService) {
        this.esClient = client;
        this.embeddingService = embeddingService;
    }

    public SearchApiResponse search(String query) {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("Query must not be blank. ");
        }

        List<SearchResult> response = new ArrayList<>();
        try {
            DocumentationHtmlParserService documentationHtmlParserService =
                    new DocumentationHtmlParserService();
            List<String> identifiers =
                    documentationHtmlParserService.extractIdentifiersFromUserQuery(query);

            SearchResponse<SearchChunk> searchResponse = esClient.search(s -> s
                            .index("developer_docs3")
                            .size(10)
                            .query(q -> q.bool(b -> b
                                    .should(sh -> sh.matchPhrase(mp -> mp
                                            .field("pageTitle")
                                            .query(query)
                                            .boost(12.0f)
                                    ))
                                    .should(sh -> sh.matchPhrase(mp -> mp
                                            .field("sectionPath")
                                            .query(query)
                                            .boost(8.0f)
                                    ))
                                    .should(sh -> sh.multiMatch(m -> m
                                            .query(query)
                                            .fields("pageTitle^6", "sectionPath^4", "textContent")
                                            .operator(Operator.And)
                                            .boost(2.0f)
                                    ))
                                    .should(sh -> sh.terms(t -> t
                                            .field("identifiers")
                                            .terms(v -> v.value(
                                                    identifiers.stream()
                                                            .map(FieldValue::of)
                                                            .toList()
                                            ))
                                    ))
                                    .minimumShouldMatch("1")
                            )),
                    SearchChunk.class
            );

            for (var hit : searchResponse.hits().hits()) {
                SearchChunk doc = hit.source();
                if (doc == null) {
                    continue;
                }

                response.add(SearchResult.builder()
                        .chunkId(hit.id())
                        .sectionId(doc.chunkId())
                        .pageTitle(doc.pageTitle())
                        .sectionPath(doc.sectionPath())
                        .content(doc.textContent())
                        .sectionUrl(doc.sectionUrl())
                        .url(doc.sourceUrl())
                        .score(hit.score())
                        .build());
            }
            return new SearchApiResponse(query, response);
        } catch (Exception e) {
            throw new SearchServiceException(
                    "Unable to query search index: " + e.getMessage(),
                    e
            );
        }
    }

    public SearchApiResponse vectorSearch(String query) {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("Query must not be blank. ");
        }

        List<SearchResult> response = new ArrayList<>();
        try {
            List<Float> searchQueryEmbedding = embeddingService.generateEmbeddings(query);
            SearchResponse<SearchChunk> searchResponse = esClient.search(s -> s
                            .index("developer_docs3")
                            .knn(k -> k
                                    .field("embedding")
                                    .queryVector(searchQueryEmbedding)
                                    .k(10)
                                    .numCandidates(100)
                            ),
                    SearchChunk.class
            );

            for (var hit : searchResponse.hits().hits()) {
                SearchChunk doc = hit.source();
                if (doc == null) {
                    continue;
                }

                response.add(SearchResult.builder()
                        .chunkId(hit.id())
                        .sectionId(doc.chunkId())
                        .pageTitle(doc.pageTitle())
                        .sectionPath(doc.sectionPath())
                        .content(doc.textContent())
                        .sectionUrl(doc.sectionUrl())
                        .url(doc.sourceUrl())
                        .score(hit.score())
                        .build());
            }
            return new SearchApiResponse(query, response);
        } catch (Exception e) {
            throw new SearchServiceException(
                    "Unable to perform vector search: " + e.getMessage(),
                    e
            );
        }
    }

    private void addRanks(
            @NonNull List<SearchResult> results,
            Map<String, Integer> ranks,
            Map<String, Double> rrfScores,
            Map<String, SearchResult> resultsById) {

        for (int i = 0; i < results.size(); i++) {
            SearchResult result = results.get(i);
            String id = result.getChunkId();
            int rank = i + 1;

            ranks.put(id, rank);

            double contribution = 1.0 / (RRF_K + rank);
            rrfScores.put(
                    id,
                    rrfScores.getOrDefault(id, 0.0) + contribution
            );

            resultsById.putIfAbsent(id, result);
        }
    }

    public SearchApiResponse hybridSearch(String query) {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("Query must not be blank. ");
        }

        try {
            List<SearchResult> bm25Results = search(query).getResults();
            List<SearchResult> vectorResults = vectorSearch(query).getResults();

            HashMap<String, SearchResult> resultsById = new HashMap<>();
            Map<String, Integer> bm25Ranks = new HashMap<>();
            Map<String, Integer> vectorRanks = new HashMap<>();
            Map<String, Double> rrfScores = new HashMap<>();

            addRanks(bm25Results, bm25Ranks, rrfScores, resultsById);
            addRanks(vectorResults, vectorRanks, rrfScores, resultsById);

            List<SearchResult> hybridResults = new ArrayList<>();

            for (Map.Entry<String, Double> entry : rrfScores.entrySet()) {
                SearchResult result = resultsById.get(entry.getKey());
                result.setScore(entry.getValue());
                hybridResults.add(result);
            }

            hybridResults.sort(
                    (a, b) -> Double.compare(b.getScore(), a.getScore())
            );

            return new SearchApiResponse(query, hybridResults);
        } catch (SearchServiceException e) {
            throw e;
        } catch (Exception e) {
            throw new SearchServiceException(
                    "Unable to perform hybrid search: " + e.getMessage(),
                    e
            );
        }
    }
}
