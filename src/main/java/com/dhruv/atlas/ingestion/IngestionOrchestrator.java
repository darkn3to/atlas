package com.dhruv.atlas.ingestion;

import co.elastic.clients.elasticsearch.core.BulkResponse;
import com.dhruv.atlas.entity.DiscoveredPage;
import com.dhruv.atlas.ingestion.embeddings.EmbeddingService;
import com.dhruv.atlas.ingestion.model.DocumentationPage;
import com.dhruv.atlas.ingestion.model.SectionChunk;
import com.dhruv.atlas.ingestion.pagediscovery.SitemapDiscoveryStrategy;
import com.dhruv.atlas.ingestion.parser.DocumentationHtmlParserService;
import com.dhruv.atlas.ingestion.parser.HtmlContentExtractorService;
import com.dhruv.atlas.service.PersistenceService;
import com.dhruv.atlas.utils.Utils;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.nodes.Document;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static com.dhruv.atlas.utils.Utils.fetchDocument;

@Slf4j
@Service
public class IngestionOrchestrator {
    private final PersistenceService persistenceService;
    
    private final SearchIndexService searchIndexService;
    
    private final HtmlContentExtractorService htmlContentExtractorService;
    
    private final DocumentationHtmlParserService documentationHtmlParserService;
    
    private final SitemapDiscoveryStrategy sitemapDiscoveryStrategy;

    private final Chunker chunker;
    public IngestionOrchestrator(
            PersistenceService persistenceService,
            SearchIndexService searchIndexService,
            HtmlContentExtractorService htmlContentExtractorService,
            DocumentationHtmlParserService documentationHtmlParserService,
            SitemapDiscoveryStrategy sitemapDiscoveryStrategy,
            Chunker chunker
    ) {
        this.persistenceService = persistenceService;
        this.searchIndexService = searchIndexService;
        this.htmlContentExtractorService = htmlContentExtractorService;
        this.documentationHtmlParserService = documentationHtmlParserService;
        this.sitemapDiscoveryStrategy = sitemapDiscoveryStrategy;
        this.chunker = chunker;
    }

    public void ingest() {
        AtomicInteger counter = new AtomicInteger(0);

        sitemapDiscoveryStrategy.discover(node -> {
            String url = node.url();
            try {
                DiscoveredPage page = persistenceService.registerDiscoveredPage(
                        node.source(),
                        url,
                        node.lastMod()
                );

                Document document = fetchDocument(url);
                var result = htmlContentExtractorService.extract(
                        url,
                        document.html()
                );
                if (result.html() == null || result.html().isBlank()) {
                    log.warn("No content extracted from page: {}. ", url);
                    return;
                }

                String contentHash = Utils.generateHash(result.html());
                if (contentHash.equals(page.getContentHash())) {
                    log.debug("Skipping unchanged page: {}. ", url);
                    return;
                }

                log.debug("Processing page: {}. ", url);

                DocumentationPage documentationPage =
                        documentationHtmlParserService.parse(
                                url,
                                result.html(),
                                document.html()
                        );

                List<SectionChunk> sectionChunks = chunker
                        .performChunking(documentationPage);

                boolean indexedWithoutErrors = searchIndexService.indexChunks(page, sectionChunks);
                if (indexedWithoutErrors) {
                    persistenceService
                            .markPageIndexed(page, contentHash);
                }

                System.out.println("Processed pages: " + counter.incrementAndGet());
            } catch (Exception e) {
                log.error("Fatal error processing page: {}. Skipping to next page.", url, e);
            }
        });
    } 
}
