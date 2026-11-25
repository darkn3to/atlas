package com.dhruv.atlas.ingestion;

import com.dhruv.atlas.ingestion.embeddings.EmbeddingService;
import com.dhruv.atlas.ingestion.model.*;
import com.dhruv.atlas.utils.Utils;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;

import java.util.*;

import static com.dhruv.atlas.utils.Utils.generateChunkId;
import static com.dhruv.atlas.utils.Utils.generateSectionId;

@Slf4j
//@Service
public class Chunker {
    private final int maxChunkSize;
    private final EmbeddingService embeddingService;

    public Chunker(int maxChunkSize, @NonNull EmbeddingService embeddingService) {
        if (maxChunkSize <= 0) {
            throw new IllegalArgumentException("maxChunkSize must be positive, got: " + maxChunkSize);
        }
        this.maxChunkSize = maxChunkSize;
        this.embeddingService = Objects.requireNonNull(embeddingService, "embeddingService must not be null");
    }

    private @NonNull SearchChunk buildChunk(
            @NonNull DocumentationPage page,
            @NonNull String sectionId,
            @NonNull StringBuilder contentBuffer,
            @NonNull List<String> sectionPath,
            String sectionUrl,
            @NonNull Set<String> identifiers
    ) {
        String text = contentBuffer.toString().trim();
        List<Float> embedding = embeddingService.generateEmbeddings(text);
        String finalSectionUrl = (sectionUrl != null) ? page.sourceUrl() + sectionUrl : null;

        log.debug("Processing heading: {}", sectionPath.getLast());

        String chunkId = generateChunkId(page.sourceUrl(), sectionPath, text);

        return new SearchChunk(
                chunkId,
                sectionId,
                text,
                page.sourceUrl(),
                sectionPath,
                finalSectionUrl,
                page.title(),
                embedding,
                List.copyOf(identifiers)
        );
    }

    private @NonNull SectionChunk buildSectionChunk(
            String sectionId,
            String sectionUrl,
            @NonNull List<String> sectionPath,
            @NonNull StringBuilder sectionContentBuffer,
            @NonNull List<SearchChunk> chunks
    ) {
        String contentHash = Utils.generateHash(sectionContentBuffer.toString().trim());

        return new SectionChunk(
                sectionId,
                sectionUrl,
                sectionPath,
                contentHash,
                List.copyOf(chunks)
        );
    }

    private void flushSection(
            @NonNull DocumentationPage page,
            @NonNull String sectionId,
            @NonNull List<String> sectionPath,
            String sectionUrl,
            @NonNull StringBuilder contentBuffer,
            @NonNull StringBuilder sectionContentBuffer,
            @NonNull Set<String> identifiers,
            @NonNull List<SearchChunk> currentSectionChunks,
            @NonNull List<SectionChunk> sectionChunks
    ) {
        if (!contentBuffer.isEmpty()) {
            SearchChunk chunk = buildChunk(
                    page,
                    sectionId,
                    contentBuffer,
                    sectionPath,
                    sectionUrl,
                    identifiers
            );
            currentSectionChunks.add(chunk);
        }

        if (!currentSectionChunks.isEmpty()) {
            sectionChunks.add(buildSectionChunk(
                    sectionId,
                    sectionUrl,
                    sectionPath,
                    sectionContentBuffer,
                    currentSectionChunks
            ));
        }
    }

    public List<SectionChunk> performChunking(
            @NonNull DocumentationPage documentationPage
    ) {
        List<SectionChunk> sectionChunks = new ArrayList<>();
        List<SearchChunk> currentSectionChunks = new ArrayList<>();

        List<String> currentSectionPath = null;
        String currentSectionId = null;
        String currentSectionUrl = null;

        StringBuilder contentBuffer = new StringBuilder();
        StringBuilder sectionContentBuffer = new StringBuilder();
        Set<String> identifiers = new LinkedHashSet<>();

        for (ContentBlock cb : documentationPage.blocks()) {
            List<String> blockSectionPath = cb.sectionPath();

            boolean sectionChanged = (currentSectionPath != null)
                    && !Objects.equals(currentSectionPath, blockSectionPath);

            if (sectionChanged) {
                flushSection(
                        documentationPage,
                        currentSectionId,
                        currentSectionPath,
                        currentSectionUrl,
                        contentBuffer,
                        sectionContentBuffer,
                        identifiers,
                        currentSectionChunks,
                        sectionChunks
                );

                contentBuffer = new StringBuilder();
                sectionContentBuffer = new StringBuilder();
                identifiers = new LinkedHashSet<>();
                currentSectionChunks = new ArrayList<>();
                currentSectionUrl = null;
            }

            if (sectionChanged || currentSectionPath == null) {
                currentSectionPath = new ArrayList<>(blockSectionPath);
                currentSectionId = generateSectionId(documentationPage.sourceUrl(), currentSectionPath);
                //System.out.println("Chunker: " + documentationPage.sourceUrl() + " " + currentSectionPath);
            }

            if (cb.sectionUrl() != null && !cb.sectionUrl().isEmpty()) {
                currentSectionUrl = cb.sectionUrl();
            }

            if (cb.type() == ContentType.HEADING) {
                if (cb.identifiers() != null && !cb.identifiers().isEmpty()) {
                    identifiers.addAll(cb.identifiers());
                }
                continue;
            }

            String rawContent = cb.textContent();
            if (rawContent == null || rawContent.isBlank()) {
                continue;
            }
            String blockContent = rawContent.trim();

            int separatorLength = contentBuffer.isEmpty() ? 0 : 2;
            boolean sizeExceeded = (contentBuffer.length() + separatorLength + blockContent.length()) > maxChunkSize;

            if (!contentBuffer.isEmpty() && sizeExceeded) {
                SearchChunk chunk = buildChunk(
                        documentationPage,
                        currentSectionId,
                        contentBuffer,
                        currentSectionPath,
                        currentSectionUrl,
                        identifiers
                );
                currentSectionChunks.add(chunk);

                contentBuffer = new StringBuilder();
                identifiers = new LinkedHashSet<>();
            }

            if (!contentBuffer.isEmpty()) {
                contentBuffer.append("\n\n");
            }
            contentBuffer.append(blockContent);

            if (!sectionContentBuffer.isEmpty()) {
                sectionContentBuffer.append("\n\n");
            }
            sectionContentBuffer.append(blockContent);

            if (cb.identifiers() != null && !cb.identifiers().isEmpty()) {
                identifiers.addAll(cb.identifiers());
            }
        }

        if (currentSectionPath != null) {
            flushSection(
                    documentationPage,
                    currentSectionId,
                    currentSectionPath,
                    currentSectionUrl,
                    contentBuffer,
                    sectionContentBuffer,
                    identifiers,
                    currentSectionChunks,
                    sectionChunks
            );
        }

        return sectionChunks;
    }
}
