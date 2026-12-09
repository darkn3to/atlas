package com.dhruv.atlas;

import com.dhruv.atlas.entity.DiscoveredPage;
import com.dhruv.atlas.entity.IngestionSource;
import com.dhruv.atlas.entity.Outbox;
import com.dhruv.atlas.ingestion.Chunker;
import com.dhruv.atlas.ingestion.IngestionOrchestrator;
import com.dhruv.atlas.ingestion.SearchIndexService;
import com.dhruv.atlas.ingestion.embeddings.EmbeddingService;
import com.dhruv.atlas.ingestion.model.DocumentationPage;
import com.dhruv.atlas.ingestion.model.SectionChunk;
import com.dhruv.atlas.ingestion.pagediscovery.SitemapDiscoveryStrategy;
import com.dhruv.atlas.ingestion.parser.DocumentationHtmlParserService;
import com.dhruv.atlas.ingestion.parser.HtmlContentExtractorService;
import com.dhruv.atlas.repository.DocumentationSectionRepository;
import com.dhruv.atlas.service.PersistenceService;
import com.dhruv.atlas.service.TransactionOutboxWorkerService;
import com.dhruv.atlas.utils.Utils;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import static com.dhruv.atlas.utils.Utils.fetchDocument;
import static org.assertj.core.api.Fail.fail;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Slf4j
@SpringBootTest
public class DatabaseTest {
    @Autowired
    private PersistenceService persistenceService;

    @Autowired
    private SearchIndexService searchIndexService;

    @Autowired
    private DocumentationSectionRepository documentationSectionRepository;

    @Autowired
    private HtmlContentExtractorService htmlContentExtractorService;

    @Autowired
    private EmbeddingService embeddingService;

    @Autowired
    private DocumentationHtmlParserService documentationHtmlParserService;

    @Autowired
    TransactionOutboxWorkerService worker;

    @Autowired
    private SitemapDiscoveryStrategy sitemapDiscoveryStrategy;

    @Autowired
    private Chunker chunker;

    //@Test
    void test() {
        AtomicInteger counter = new AtomicInteger(0);
        

        String url = "http://localhost:8081/sample.html";
        IngestionSource src = new IngestionSource();
        src.setId(1);
        src.setName("Redis");
        src.setSourceType("Sitemap");
        src.setSourceUrl("https://redis.io/docs/latest/sitemap.xml");

        DiscoveredPage page = persistenceService.registerDiscoveredPage(
                src,
                url,
                OffsetDateTime.now(ZoneOffset.UTC)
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

        List<SectionChunk> sectionChunks =
                chunker.performChunking(documentationPage);

        searchIndexService.indexChunks(page, sectionChunks, contentHash);

        persistenceService.markPageIndexed(
                page.getId(),
                contentHash
        );

        System.out.println("Processed pages: " + counter.incrementAndGet());
    }

    //@Test
    void testflow() {
        AtomicInteger counter = new AtomicInteger(0);
        

        sitemapDiscoveryStrategy.discover(node -> {
            String url = node.url();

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

            searchIndexService.indexChunks(page, sectionChunks, contentHash);

            persistenceService.markPageIndexed(
                    page.getId(),
                    contentHash
            );

            System.out.println("Processed pages: " + counter.incrementAndGet());
        });
    }

    @Test
    void test4() throws InterruptedException {
        CountDownLatch jobClaimed = new CountDownLatch(1);
        CountDownLatch allowWorkerToContinue = new CountDownLatch(1);

        /*worker.processNextJob(jobClaimed, allowWorkerToContinue, true);

        jobClaimed.await();
        Thread.sleep(65000);
        allowWorkerToContinue.countDown();
        worker.processNextJob(jobClaimed, allowWorkerToContinue, false);*/
        worker.processNextJob();
    }

    //@Test
    void testFlowFromUrls() {
        AtomicInteger counter = new AtomicInteger(0);

        Map<Integer, List<String>> predefinedUrlsBySourceId = Map.of(
                1, List.of(
                        "http://localhost:8081/sample.html",
                        "http://localhost:8081/sample2.html"
                )
        );

        sitemapDiscoveryStrategy.discoverFromUrls(predefinedUrlsBySourceId, node -> {
            String url = node.url();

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

            searchIndexService.indexChunks(page, sectionChunks, contentHash);

            System.out.println("Processed pages: " + counter.incrementAndGet());
        });
    }
}
