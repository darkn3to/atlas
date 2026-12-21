package com.dhruv.atlas.evaluation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;

public class EvaluationDatasetBuilder {

    // Pool across retrieval modes so vector-only or lexical-only hits aren't unfairly scored as 0.
    private static final List<Endpoint> ENDPOINTS = List.of(
            new Endpoint("lexical", "http://localhost:8080/api/search?query=", 10),
            new Endpoint("vector", "http://localhost:8080/api/vector?query=", 10),
            new Endpoint("hybrid", "http://localhost:8080/api/hybridSearch?query=", 20)
    );

    // Set true to include "url" in each judgment (prevents collisions on reused headings).
    private static final boolean INCLUDE_URL = true;

    // -1 fails SearchEvaluationRunner validation intentionally until grading is done.
    private static final int UNGRADED_SENTINEL = -1;

    private static final int SNIPPET_MAX_CHARS = 400;

    private static final Path DATASET_OUTPUT =
            Path.of("target/eval/search-evaluation_hybrid.json");

    private static final Path REVIEW_OUTPUT =
            Path.of("target/eval/evaluation-review-pool.json");

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT);

    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    private static final List<QuerySpec> QUERIES = List.of(
            // A. Exact identifiers, env vars & config keys
            new QuerySpec("q001", "UV_PROJECT_ENVIRONMENT"),
            new QuerySpec("q002", "UV_LINK_MODE"),
            new QuerySpec("q003", "tool.uv.sources"),
            new QuerySpec("q004", "exclude-newer"),
            new QuerySpec("q005", "UV_COMPILE_BYTECODE"),
            new QuerySpec("q006", "requires-python"),
            // B. CLI commands & flags
            new QuerySpec("q007", "uv sync --locked"),
            new QuerySpec("q008", "uv run --with"),
            new QuerySpec("q009", "uv pip compile --universal"),
            new QuerySpec("q010", "uv build"),
            new QuerySpec("q011", "uv cache prune"),
            new QuerySpec("q012", "uv add --dev"),
            // C. Conceptual & semantic
            new QuerySpec("q013", "how to run a single Python file with inline dependencies and no project"),
            new QuerySpec("q014", "stop uv from downloading Python automatically and use system interpreter"),
            new QuerySpec("q015", "force a transitive dependency to use a specific version even if incompatible"),
            new QuerySpec("q016", "install only dependencies first so Docker layer caching is fast"),
            new QuerySpec("q017", "prevent a package from ever being downloaded from PyPI when using a private index"),
            new QuerySpec("q018", "how uv avoids duplicating packages on disk across virtual environments"),
            new QuerySpec("q019", "keep a single shared lockfile across multiple packages in a monorepo"),
            // D. Comparison & disambiguation
            new QuerySpec("q020", "difference between --frozen and --locked"),
            new QuerySpec("q021", "uv pip interface vs uv project commands"),
            new QuerySpec("q022", "optional dependencies vs dependency groups"),
            new QuerySpec("q023", "constraint-dependencies vs override-dependencies"),
            new QuerySpec("q024", "uv tool install vs uvx"),
            new QuerySpec("q025", "uv lock vs uv export"),
            // E. Guides, integrations & operational workflows
            new QuerySpec("q026", "how to migrate an existing Poetry project to uv"),
            new QuerySpec("q027", "GitHub Actions workflow caching uv dependencies"),
            new QuerySpec("q028", "authenticate with a private package registry using credentials or keyring"),
            new QuerySpec("q029", "pin a specific Python version for a directory"),
            new QuerySpec("q030", "resolve the oldest compatible versions of direct dependencies to test lower bounds"),
            new QuerySpec("q031", "run uv completely without internet access"),
            // F. Short, underspecified & lexical-trap
            new QuerySpec("q032", "editable install"),
            new QuerySpec("q033", "pre-release packages"),
            new QuerySpec("q034", "corporate proxy SSL certificate error"),
            new QuerySpec("q035", "delete unused wheels without wiping everything")
    );

    public static void main(String[] args) throws Exception {
        ObjectNode datasetRoot = MAPPER.createObjectNode();
        datasetRoot.put("version", 1);
        ArrayNode datasetQueries = datasetRoot.putArray("queries");

        ObjectNode reviewRoot = MAPPER.createObjectNode();
        reviewRoot.put("version", 1);
        reviewRoot.put("includeUrl", INCLUDE_URL);
        ArrayNode reviewQueries = reviewRoot.putArray("queries");

        int totalCandidates = 0;
        int totalCollisions = 0;

        for (QuerySpec query : QUERIES) {
            Map<String, Candidate> pooled = new LinkedHashMap<>();

            for (Endpoint endpoint : ENDPOINTS) {
                JsonNode response = search(endpoint, query.text());
                JsonNode results = response.path("results");

                if (!results.isArray()) {
                    throw new IllegalStateException(
                            "Response has no results array for ["
                                    + endpoint.name() + "] query: " + query.text());
                }

                int limit = Math.min(endpoint.maxResults(), results.size());
                for (int i = 0; i < limit; i++) {
                    JsonNode result = results.get(i);
                    String sectionPath = readSectionPath(result.path("sectionPath"));
                    String url = result.path("url").asText("").trim();

                    if (sectionPath.isBlank()) {
                        System.out.printf(
                                "%s [%s] | SKIPPED rank %d: blank sectionPath (url=%s)%n",
                                query.id(), endpoint.name(), i + 1, url);
                        continue;
                    }

                    String key = INCLUDE_URL ? (url + "\n" + sectionPath) : sectionPath;
                    int rank = i + 1;

                    Candidate existing = pooled.get(key);
                    if (existing == null) {
                        Candidate c = new Candidate(
                                sectionPath,
                                url,
                                result.path("sectionUrl").asText("").trim(),
                                result.path("pageTitle").asText("").trim(),
                                makeSnippet(result.path("content").asText(""), SNIPPET_MAX_CHARS)
                        );
                        c.sourceRanks.put(endpoint.name(), rank);
                        pooled.put(key, c);
                    } else {
                        existing.sourceRanks.putIfAbsent(endpoint.name(), rank);

                        // Flag when different URLs share the same joined sectionPath (only when INCLUDE_URL=false).
                        if (!INCLUDE_URL
                                && !url.isBlank()
                                && !existing.url.isBlank()
                                && !existing.url.equals(url)) {
                            existing.collidingUrls.add(existing.url);
                            existing.collidingUrls.add(url);
                        }
                    }
                }
            }

            ObjectNode dq = datasetQueries.addObject();
            dq.put("id", query.id());
            dq.put("text", query.text());
            ArrayNode dJudgments = dq.putArray("judgments");

            ObjectNode rq = reviewQueries.addObject();
            rq.put("id", query.id());
            rq.put("text", query.text());
            ArrayNode rCandidates = rq.putArray("candidates");

            int queryCollisions = 0;
            for (Candidate c : pooled.values()) {
                ObjectNode j = dJudgments.addObject();
                if (INCLUDE_URL && !c.url.isBlank()) {
                    j.put("url", c.url);
                }
                j.put("sectionPath", c.sectionPath);
                j.put("relevance", UNGRADED_SENTINEL);

                ObjectNode r = rCandidates.addObject();
                r.put("sectionPath", c.sectionPath);
                r.put("url", c.url);
                r.put("sectionUrl", c.sectionUrl);
                r.put("pageTitle", c.pageTitle);

                ObjectNode retrievedBy = r.putObject("retrievedBy");
                for (Map.Entry<String, Integer> entry : c.sourceRanks.entrySet()) {
                    retrievedBy.put(entry.getKey(), entry.getValue());
                }

                r.put("snippet", c.snippet);
                r.put("relevance", UNGRADED_SENTINEL);

                if (!c.collidingUrls.isEmpty()) {
                    ArrayNode collisions = r.putArray("collidingUrls");
                    for (String collidingUrl : c.collidingUrls) {
                        collisions.add(collidingUrl);
                    }
                    queryCollisions++;
                }
            }

            totalCandidates += pooled.size();
            totalCollisions += queryCollisions;
            System.out.printf(
                    Locale.ROOT,
                    "%s | %2d unique sections pooled%s%n",
                    query.id(),
                    pooled.size(),
                    queryCollisions > 0 ? (" | WARNING: " + queryCollisions + " URL collision(s)") : "");
        }

        writeJson(DATASET_OUTPUT, datasetRoot);
        writeJson(REVIEW_OUTPUT, reviewRoot);

        System.out.println("\n=== Dataset Build Summary ===");
        System.out.printf(Locale.ROOT, "Queries: %d%n", QUERIES.size());
        System.out.printf(Locale.ROOT, "Total pooled sections: %d (avg %.1f/query)%n",
                totalCandidates, (double) totalCandidates / QUERIES.size());
        if (totalCollisions > 0) {
            System.out.printf(
                    Locale.ROOT,
                    "URL collisions detected: %d (consider setting INCLUDE_URL = true)%n",
                    totalCollisions);
        }
        System.out.println("Draft dataset:   " + DATASET_OUTPUT.toAbsolutePath());
        System.out.println("Review worksheet:" + REVIEW_OUTPUT.toAbsolutePath());
    }

    private static JsonNode search(Endpoint endpoint, String query) throws Exception {
        String encodedQuery = URLEncoder.encode(query, StandardCharsets.UTF_8);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(endpoint.baseUrl() + encodedQuery))
                .timeout(Duration.ofSeconds(120))
                .GET()
                .build();

        HttpResponse<String> response = CLIENT.send(
                request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException(
                    "Endpoint [" + endpoint.name() + "] returned HTTP "
                            + response.statusCode()
                            + " for query: " + query);
        }

        return MAPPER.readTree(response.body());
    }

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

    private static String makeSnippet(String content, int maxChars) {
        if (content == null || content.isBlank()) {
            return "";
        }
        String collapsed = content.replaceAll("\\s+", " ").trim();
        if (collapsed.length() <= maxChars) {
            return collapsed;
        }
        return collapsed.substring(0, maxChars) + "...";
    }

    private static void writeJson(Path path, JsonNode root) throws Exception {
        if (path.getParent() != null) {
            Files.createDirectories(path.getParent());
        }
        MAPPER.writeValue(path.toFile(), root);
    }

    private record Endpoint(String name, String baseUrl, int maxResults) {}

    private record QuerySpec(String id, String text) {}

    private static final class Candidate {
        final String sectionPath;
        final String url;
        final String sectionUrl;
        final String pageTitle;
        final String snippet;
        final Map<String, Integer> sourceRanks = new LinkedHashMap<>();
        final Set<String> collidingUrls = new LinkedHashSet<>();

        Candidate(
                String sectionPath,
                String url,
                String sectionUrl,
                String pageTitle,
                String snippet) {
            this.sectionPath = sectionPath;
            this.url = url;
            this.sectionUrl = sectionUrl;
            this.pageTitle = pageTitle;
            this.snippet = snippet;
        }
    }
}
