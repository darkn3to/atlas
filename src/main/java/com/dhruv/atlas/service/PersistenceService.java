package com.dhruv.atlas.service;

import com.dhruv.atlas.entity.DiscoveredPage;
import com.dhruv.atlas.entity.DocumentationSection;
import com.dhruv.atlas.entity.IngestionSource;
import com.dhruv.atlas.repository.DiscoveredPageRepository;
import com.dhruv.atlas.repository.DocumentationSectionRepository;
import com.dhruv.atlas.repository.IngestionSourceRepository;
import jakarta.persistence.EntityNotFoundException;
import jakarta.transaction.Transactional;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@Service
public class PersistenceService {
    private final DocumentationSectionRepository documentationSectionRepository;

    public final IngestionSourceRepository ingestionSourceRepository;

    public final DiscoveredPageRepository discoveredPageRepository;

    public PersistenceService(DocumentationSectionRepository documentationSectionRepository,
                              IngestionSourceRepository ingestionSourceRepository,
                              DiscoveredPageRepository discoveredPageRepository) {
        this.documentationSectionRepository = documentationSectionRepository;
        this.ingestionSourceRepository = ingestionSourceRepository;
        this.discoveredPageRepository = discoveredPageRepository;
    }

    public IngestionSource registerIngestionSource(String name, String sourceType, String sourceUrl) {
        IngestionSource source = new IngestionSource();
        source.setName(name);
        source.setSourceType(sourceType);
        source.setSourceUrl(sourceUrl);

        return ingestionSourceRepository.save(source);
    }

    public List<IngestionSource> getIngestionSources() {
        return ingestionSourceRepository.findAllByOrderByIdAsc();
    }

    public Set<String> findUrlsBySourceId(int id) {
        return discoveredPageRepository.findUrlsBySourceId(id);
    }

    public List<Long> findIdsBySourceIdAndUrls(int source_id, Set<String> deletedPageUrls) {
        return discoveredPageRepository.findIdsBySourceIdAndUrls(source_id, deletedPageUrls);
    }

    public DiscoveredPage registerDiscoveredPage(
            IngestionSource source,
            String url,
            OffsetDateTime lastModified
    ) {
        DiscoveredPage page = discoveredPageRepository
                .findBySourceAndUrl(source, url)
                .orElseGet(() -> {
                    DiscoveredPage newPage = new DiscoveredPage();
                    newPage.setSource(source);
                    newPage.setUrl(url);
                    return newPage;
                });

        page.setLastModified(lastModified);
        page.setLastSeenAt(OffsetDateTime.now(ZoneOffset.UTC));

        return discoveredPageRepository.save(page);
    }

    @Transactional
    public void deleteDiscoveredPage(Long pageId) {
        discoveredPageRepository.deleteByPageId(pageId);
    }

    @Transactional
    public void markPageIndexed(Long pageId, String contentHash) {
        DiscoveredPage page = discoveredPageRepository.findById(pageId)
                .orElseThrow(() ->
                        new IllegalStateException("Page not found: " + pageId)
                );

        page.setContentHash(contentHash);
        page.setLastIndexedAt(OffsetDateTime.now(ZoneOffset.UTC));
    }

    public Optional<DocumentationSection> findDocumentationSection(String sectionId) {
        return documentationSectionRepository.findById(sectionId);
    }

    public DocumentationSection registerDocumentationSection(
            String sectionId,
            DiscoveredPage page,
            String heading,
            String sectionUrl
            ) {
        DocumentationSection documentationSection = new DocumentationSection();
        documentationSection.setId(sectionId);
        documentationSection.setDiscoveredPage(page);
        documentationSection.setHeading(heading);
        documentationSection.setSectionUrl(sectionUrl);

        return documentationSectionRepository.save(documentationSection);
    }

    public DocumentationSection indexChunk(
            String sectionId,
            DiscoveredPage page,
            String heading,
            String sectionUrl,
            String contentHash
    ) {
        DocumentationSection documentationSection = new DocumentationSection();
        documentationSection.setId(sectionId);
        documentationSection.setDiscoveredPage(page);
        documentationSection.setHeading(heading);
        documentationSection.setSectionUrl(sectionUrl);
        documentationSection.setContentHash(contentHash);
        documentationSection.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));

        return documentationSectionRepository.save(documentationSection);
    }

    public void markSectionIndexed(@NonNull String sectionId, String contentHash) {
        DocumentationSection documentationSection =
                documentationSectionRepository.findById(sectionId)
                        .orElseThrow(() -> new EntityNotFoundException(
                                "Section not found: " + sectionId
                        ));

        documentationSection.setContentHash(contentHash);
        documentationSection.setUpdatedAt(
                OffsetDateTime.now(ZoneOffset.UTC)
        );

        documentationSectionRepository.save(documentationSection);
    }

    @Transactional
    public void deleteSectionsByIds(List<String> sectionIds) {
        documentationSectionRepository.deleteDocumentationSectionsByIdIn(sectionIds);
    }

    public List<String> findSectionIdsByPageId(Long pageId) {
        return documentationSectionRepository.findSectionIdsByPageId(pageId);
    }
}
