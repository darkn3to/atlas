<div align="center">
  <h1>Atlas - A Hybrid Documentation Search Engine</h1>
  <p>A reliable, incremental developer documentation search engine built with Spring Boot.</p>
</div>

Atlas decouples document ingestion from real-time search, supporting **Keyword (BM25)**, **Semantic (kNN Vector)**, and **Hybrid (RRF + Cross-Encoder Reranking)** retrieval.

## Features

• **Incremental Ingestion Pipeline**: Discovers pages via sitemaps, extracts clean content using a Readability service, and performs SHA-256 change detection at the page, section, and chunk levels.

• **Transactional Outbox Pattern**: Designed for eventual consistency between PostgreSQL (source of truth) and Elasticsearch (search index) with `FOR UPDATE SKIP LOCKED` concurrency, retries, and stale job recovery.

• **Automatic Cleanup & Reconciliation**: Detects deleted pages and sections, cleaning up obsolete Elasticsearch chunks via Point in Time (PIT) and `search_after` pagination before removing database records.

• **Multi-Mode Search**: Supports lexical matching (BM25 + extracted technical identifiers), dense vector kNN search, and hybrid search combining both via Reciprocal Rank Fusion (RRF) and an optional local ONNX cross-encoder reranker.

• **Resilient Startup**: Decouples Elasticsearch client creation and ONNX reranker loading from application startup so missing external services do not prevent the Spring Boot context from booting.

## System Design

<img width="4512" height="8384" alt="darkn3to-atlas-diagram" src="https://github.com/user-attachments/assets/a449db9e-3653-4574-8bc7-09ece811087e" />

Atlas is separated into three subsystems—**Search**, **Ingestion**, and **Indexing**—ensuring that crawling, parsing, and embedding workloads remain modular and isolated from search logic.

### 1. Ingestion Subsystem

• **`IngestionController`**: Accepts ingestion requests and initiates documentation processing.

• **`PersistenceService`**: Manages source definitions (`IngestionSource`) and discovered pages (`DiscoveredPage`) in PostgreSQL.

• **`SitemapDiscoveryStrategy`**: Crawls `<urlset>` sitemaps to discover documentation URLs and `lastmod` metadata.

• **`DocumentationHtmlParserService` & `HtmlContentExtractorService`**: Delegates raw HTML to the Readability service to strip boilerplate, parses heading hierarchies (`sectionPath`), and extracts technical identifiers.

• **`Chunker`**: Splits documentation sections into chunks targeting ~2000 characters (`MAX_CHUNK_SIZE = 2000`) and generates content-based chunk IDs. *(Note: a single long content block may exceed 2000 characters.)*

• **`EmbeddingService`**: Generates dense vector embeddings for each chunk using Ollama (`nomic-embed-text`).

• **`TransactionalOutboxService`**: Records indexing and deletion events into the PostgreSQL outbox table.

### 2. Indexing Subsystem

• **`TransactionalOutboxWorkerService`**: Polls `Outbox` records, handles retries and stale job recovery (for jobs stuck in `PROCESSING`), and pushes idempotent updates to `ElasticSearchRepository`.

• **`Elasticsearch`**: Stores indexed chunks, metadata (`pageTitle`, `sectionPath`, `identifiers`), and dense vector embeddings in the configured index.

### 3. Search Subsystem

• **`SearchController`**: Exposes REST endpoints for keyword, semantic, and hybrid search.

• **`SearchService`**: Orchestrates query identifier extraction, query embedding, Elasticsearch retrieval, and Reciprocal Rank Fusion (RRF).

• **`Reranker`**: Optionally reorders the top `rerank-limit` hybrid candidates using a local ONNX cross-encoder model. Returned scores remain the original RRF scores.

• **`SearchApiResponse`**: Returns structured results containing chunk metadata, excerpts, URLs, and relevance scores.

## How Ingestion Works

Atlas uses a multi-level incremental ingestion pipeline backed by a **Transactional Outbox** to keep PostgreSQL and Elasticsearch consistent.

### Multi-Level Change Detection

• **Page-Level**: SHA-256 hashes identify whether a page's content has changed. Unchanged pages skip further processing. `last_seen_at` updates during discovery, while `last_indexed_at` and `content_hash` update only after successful indexing.

• **Section-Level**: Each documentation section has its own content hash. Atlas identifies **new**, **modified**, **unchanged**, and **deleted** sections so only affected sections are reprocessed.

• **Chunk-Level Reconciliation**: Content-based chunk IDs allow Atlas to compare old vs. new chunks for any modified section:
  • **New IDs** → Indexed in Elasticsearch.
  • **Stale IDs** → Deleted from Elasticsearch.
  • **Matching IDs** → Skipped.

### Deletion & Cleanup Reconciliation

• **Deleted Sections**: Computed as `Existing section IDs - Incoming section IDs`. Existing chunk IDs are fetched from Elasticsearch using **Point in Time (PIT)**, `search_after` pagination, and `_shard_doc` sorting.

• **Deleted Pages**: Computed as `existingPageUrls - incomingPageUrls` after sitemap discovery completes.

• **Safe Deletion Order**: A reusable `deleteChunks()` operation executes bulk deletes and checks individual item responses. Failed sections are skipped rather than marked deleted, and **PostgreSQL records are removed only after Elasticsearch cleanup succeeds**.

### Transactional Outbox & Reliability Guarantees

• **Concurrent Workers**: Pending jobs are claimed with `FOR UPDATE SKIP LOCKED`, claim tokens, and locking metadata.

• **Concurrent Ingestion**: Changes arriving for a `PENDING` outbox event are folded into the existing event; changes arriving while an event is already `PROCESSING` create a new outbox event.

• **Idempotent Elasticsearch Operations**: Retrying an event after Elasticsearch succeeds but PostgreSQL fails will not produce duplicate or inconsistent indexed content.

• **Stale Job Recovery**: Identifies jobs stuck in `PROCESSING` past the recovery threshold and returns eligible jobs to `PENDING`.

• **No Startup Dependency on Elasticsearch**: The Elasticsearch client is constructed without a connectivity check, so temporary outages are handled gracefully instead of crashing application startup.

## Requirements / Dependencies

• **JDK 23** - Java Development Kit (as specified in `pom.xml`).

• **Maven** - Build automation tool (`mvn`).

• **PostgreSQL** - Stores ingestion metadata, section hashes, and the transactional outbox.

• **Elasticsearch** - Stores searchable chunks and supports kNN vector search.

• **Ollama** - Local embedding server running at `http://localhost:11434` with the **`nomic-embed-text`** model pulled.

• **Readability Service** - External [microservice](https://github.com/darkn3to/readability) for clean HTML content extraction (default: `http://localhost:3000`).

• **ONNX Reranker Model (Optional)** - Local cross-encoder model and `tokenizer.json` for hybrid reranking.

## Configuration (`application.yml`)

Create `src/main/resources/application.yml` locally (not checked into the repository) and configure Atlas under the `atlas:` prefix:

```yaml
atlas:
  es-index: developer_docs
  search:
    search-limit: 20
    rrf-k: 60
  readability:
    service:
      url: http://localhost:3000
  reranker:
    rerank: true
    rerank-limit: 15
    dir: reranker
    max_tokens: 256
```

| Property | Default / Example | Description |
| :--- | :--- | :--- |
| `atlas.es-index` | `developer_docs` | Name of the Elasticsearch index used for storing and querying documentation chunks. |
| `atlas.search.search-limit` | `20` | Maximum number of candidate results fetched from Elasticsearch per retrieval stage (lexical and vector). |
| `atlas.search.rrf-k` | `60` | Smoothing constant $k$ for Reciprocal Rank Fusion: $\text{score}(d) = \sum \frac{1}{k + \text{rank}(d)}$. |
| `atlas.readability.service.url` | `http://localhost:3000` | Base URL of the Readability microservice used to extract clean article content from HTML pages. |
| `atlas.reranker.rerank` | `true` | Enables or disables local cross-encoder reranking during hybrid search. |
| `atlas.reranker.rerank-limit` | `15` | Number of top RRF-fused candidates passed to the cross-encoder reranker for reordering. |
| `atlas.reranker.dir` | `reranker` | Directory path containing the local ONNX reranker model files and `tokenizer.json`. |
| `atlas.reranker.max_tokens` | `256` | Maximum token sequence length for query + chunk pairs fed into the reranker; longer inputs are truncated. |

*(Note: The target chunk size is currently a constant `MAX_CHUNK_SIZE = 2000` inside `Chunker.java` and is not configurable via YAML.)*

## Usage

1. Clone the repository by using the command:
   ```bash
   git clone https://github.com/darkn3to/atlas.git
   ```

2. Navigate to the cloned directory:
   ```bash
   cd atlas
   ```

3. Ensure **PostgreSQL**, **Elasticsearch**, **Ollama** (with `nomic-embed-text`), and the **Readability service** are running, and create your local `src/main/resources/application.yml`.

4. Start the application using Maven:
   ```bash
   mvn spring-boot:run
   ```

5. Query the REST API on `http://localhost:8080`:

| Method | Endpoint | Description |
| :--- | :--- | :--- |
| `GET` | `/api/search?query=<text>` | **Keyword search** (BM25 + extracted identifiers) |
| `GET` | `/api/vector?query=<text>` | **Semantic search** (dense vector kNN) |
| `GET` | `/api/hybridSearch?query=<text>` | **Hybrid search** (BM25 + Vector fused with RRF and optional reranking) |

### Example Response

```json
{
  "query": "UV_PROJECT_ENVIRONMENT",
  "results": [
    {
      "chunkId": "chk_01j...",
      "sectionId": "sec_01j...",
      "pageTitle": "Environment Variables",
      "sectionPath": ["Reference", "Environment Variables"],
      "content": "UV_PROJECT_ENVIRONMENT specifies the path to the virtual environment...",
      "url": "https://docs.astral.sh/uv/reference/environment/",
      "sectionUrl": "https://docs.astral.sh/uv/reference/environment/#uv_project_environment",
      "score": 0.0327
    }
  ]
}
```
