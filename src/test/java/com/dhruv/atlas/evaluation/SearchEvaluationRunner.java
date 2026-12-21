
package com.dhruv.atlas.evaluation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;

public class SearchEvaluationRunner {

    private static final String DEFAULT_ENDPOINT =
            "http://localhost:8080/api/hybridSearch?query=";

    private static final int K = 10;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final HttpClient CLIENT = HttpClient.newHttpClient();

    private static String readSectionPath(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return "";
        }
        if (node.isArray()) {
            List<String> parts = new ArrayList<>();
            for (JsonNode item : node) {
                String text = item.asText("").trim();
                if (!text.isEmpty()) {
                    parts.add(text);
                }
            }
            return String.join(" / ", parts);
        }
        return node.asText("").trim();
    }

    private static Map<String, Integer> buildJudgments(JsonNode judgments) {
        Map<String, Integer> relevance = new HashMap<>();

        for (JsonNode judgment : judgments) {
            String path = readSectionPath(judgment.path("sectionPath"));
            String url = judgment.path("url").asText("").trim();

            if (path.isBlank()) {
                throw new IllegalArgumentException(
                        "Every judgment needs a sectionPath");
            }

            JsonNode relNode = judgment.path("relevance");
            if (!relNode.isIntegralNumber()) {
                throw new IllegalArgumentException(
                        "Relevance must be an integer between 0 and 3: " + path);
            }

            int score = relNode.asInt();
            if (score < 0 || score > 3) {
                throw new IllegalArgumentException(
                        "Relevance must be between 0 and 3: " + path);
            }

            String key = judgmentKey(url, path);
            if (relevance.putIfAbsent(key, score) != null) {
                throw new IllegalArgumentException(
                        "Duplicate judgment for section: " + path);
            }
        }

        return relevance;
    }

    private static String findMatchedKey(
            JsonNode result,
            Map<String, Integer> judgments) {
        String path = readSectionPath(result.path("sectionPath"));
        String url = result.path("url").asText("").trim();

        String fullKey = sectionKey(url, path);
        if (judgments.containsKey(fullKey)) {
            return fullKey;
        }
        if (judgments.containsKey(path)) {
            return path;
        }
        return null;
    }

    private static double dcg(
            List<JsonNode> results,
            Map<String, Integer> judgments) {
        double sum = 0;
        Set<String> creditedKeys = new HashSet<>();

        for (int i = 0; i < Math.min(K, results.size()); i++) {
            String key = findMatchedKey(results.get(i), judgments);
            if (key != null && creditedKeys.add(key)) {
                int rel = judgments.get(key);
                if (rel > 0) {
                    sum += (Math.pow(2, rel) - 1)
                            / (Math.log(i + 2) / Math.log(2));
                }
            }
        }

        return sum;
    }

    private static double ndcg(
            List<JsonNode> results,
            Map<String, Integer> judgments) {
        double actualDcg = dcg(results, judgments);

        List<Integer> idealScores = new ArrayList<>(judgments.values());
        idealScores.sort(Comparator.reverseOrder());

        double idealDcg = 0;
        for (int i = 0; i < Math.min(K, idealScores.size()); i++) {
            int rel = idealScores.get(i);
            if (rel > 0) {
                idealDcg += (Math.pow(2, rel) - 1)
                        / (Math.log(i + 2) / Math.log(2));
            }
        }

        return idealDcg == 0 ? 0 : actualDcg / idealDcg;
    }

    private static double mrr(
            List<JsonNode> results,
            Map<String, Integer> judgments) {
        for (int i = 0; i < Math.min(K, results.size()); i++) {
            String key = findMatchedKey(results.get(i), judgments);
            if (key != null && judgments.get(key) > 0) {
                return 1.0 / (i + 1);
            }
        }

        return 0;
    }

    private static double recall(
            List<JsonNode> results,
            Map<String, Integer> judgments) {
        long relevantCount = judgments.values().stream()
                .filter(score -> score > 0)
                .count();

        if (relevantCount == 0) {
            return 0;
        }

        Set<String> foundRelevant = new HashSet<>();
        for (int i = 0; i < Math.min(K, results.size()); i++) {
            String key = findMatchedKey(results.get(i), judgments);
            if (key != null && judgments.get(key) > 0) {
                foundRelevant.add(key);
            }
        }

        return (double) foundRelevant.size() / relevantCount;
    }

    public static void main(String[] args) throws Exception {
        JsonNode dataset;

        try (InputStream input = SearchEvaluationRunner.class
                .getResourceAsStream("/search-evaluation_hybrid.json")) {

            if (input == null) {
                throw new IllegalStateException(
                        "Missing search-evaluation_hybrid.json in test resources");
            }

            dataset = MAPPER.readTree(input);
        }

        JsonNode queries = dataset.path("queries");
        if (!queries.isArray()) {
            throw new IllegalStateException("Dataset has no queries array");
        }

        String endpoint = (args.length > 0 && !args[0].isBlank())
                ? args[0]
                : DEFAULT_ENDPOINT;

        for (JsonNode query : queries) {
            String warmupText = query.path("text").asText();
            JsonNode judgments = query.path("judgments");
            if (!warmupText.isBlank() && judgments.isArray() && !judgments.isEmpty()) {
                search(endpoint, warmupText);
                break;
            }
        }

        double totalNdcg = 0;
        double totalMrr = 0;
        double totalRecall = 0;
        int evaluatedQueries = 0;
        List<Double> latenciesMs = new ArrayList<>();

        for (JsonNode query : queries) {
            String queryId = query.path("id").asText();
            String queryText = query.path("text").asText();
            JsonNode judgments = query.path("judgments");

            if (!judgments.isArray() || judgments.isEmpty()) {
                System.out.printf(
                        "%s | SKIPPED: no relevance judgments%n", queryId);
                continue;
            }

            Map<String, Integer> relevanceBySection =
                    buildJudgments(judgments);

            long startNanos = System.nanoTime();
            JsonNode response = search(endpoint, queryText);
            double elapsedMs = (System.nanoTime() - startNanos) / 1_000_000.0;
            latenciesMs.add(elapsedMs);

            JsonNode results = response.path("results");
            if (!results.isArray()) {
                throw new IllegalStateException(
                        "Response has no results array for: " + queryText);
            }

            // Deduplicate sections, retaining their first-ranked chunk.
            List<JsonNode> uniqueResults = new ArrayList<>();
            Set<String> seenSections = new HashSet<>();

            for (JsonNode result : results) {
                String sectionKey = sectionKey(
                        result.path("url").asText("").trim(),
                        readSectionPath(result.path("sectionPath")));

                if (seenSections.add(sectionKey)) {
                    uniqueResults.add(result);
                }
            }

            double ndcg = ndcg(uniqueResults, relevanceBySection);
            double mrr = mrr(uniqueResults, relevanceBySection);
            double recall = recall(uniqueResults, relevanceBySection);

            System.out.printf(
                    Locale.ROOT,
                    "%s | NDCG@%d=%.4f | MRR@%d=%.4f | Recall@%d=%.4f | %.1f ms%n",
                    queryId, K, ndcg, K, mrr, K, recall, elapsedMs);

            totalNdcg += ndcg;
            totalMrr += mrr;
            totalRecall += recall;
            evaluatedQueries++;
        }

        if (evaluatedQueries == 0) {
            System.out.println("No queries were evaluated.");
            return;
        }

        double meanLatency = latenciesMs.stream()
                .mapToDouble(Double::doubleValue)
                .average()
                .orElse(0);
        Collections.sort(latenciesMs);
        int p95Idx = Math.max(0, (int) Math.ceil(0.95 * latenciesMs.size()) - 1);
        double p95Latency = latenciesMs.get(p95Idx);

        System.out.println("\n=== Evaluation Summary ===");
        System.out.printf(Locale.ROOT, "Endpoint: %s%n", endpoint);
        System.out.printf(Locale.ROOT, "Queries: %d%n", evaluatedQueries);
        System.out.printf(Locale.ROOT, "Mean NDCG@%d: %.4f%n",
                K, totalNdcg / evaluatedQueries);
        System.out.printf(Locale.ROOT, "Mean MRR@%d: %.4f%n",
                K, totalMrr / evaluatedQueries);
        System.out.printf(Locale.ROOT, "Mean Recall@%d: %.4f%n",
                K, totalRecall / evaluatedQueries);
        System.out.printf(Locale.ROOT, "Mean Latency: %.1f ms | p95 Latency: %.1f ms%n",
                meanLatency, p95Latency);
    }

    private static JsonNode search(String endpoint, String query) throws Exception {
        String encodedQuery = URLEncoder.encode(
                query, StandardCharsets.UTF_8);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(endpoint + encodedQuery))
                .timeout(Duration.ofSeconds(120))
                .GET()
                .build();

        HttpResponse<String> response = CLIENT.send(
                request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() < 200
                || response.statusCode() >= 300) {
            throw new IllegalStateException(
                    "Search API returned HTTP "
                            + response.statusCode()
                            + " for query: " + query);
        }

        return MAPPER.readTree(response.body());
    }

    private static String sectionKey(String url, String path) {
        return url + "\n" + path;
    }

    private static String judgmentKey(String url, String path) {
        // Allows the current dataset to omit URLs.
        return url.isBlank() ? path : sectionKey(url, path);
    }
}

