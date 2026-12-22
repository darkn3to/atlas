package com.dhruv.atlas.ingestion;

import com.dhruv.atlas.ingestion.embeddings.EmbeddingService;
import com.dhruv.atlas.ingestion.model.*;
import com.dhruv.atlas.utils.Utils;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Service;

import java.util.*;

import static com.dhruv.atlas.utils.Utils.generateChunkId;
import static com.dhruv.atlas.utils.Utils.generateSectionId;

@Slf4j
@Service
public class Chunker {
    private static final int MAX_CHUNK_SIZE = 2000;

    private final EmbeddingService embeddingService;

    public Chunker(EmbeddingService embeddingService) {
        this.embeddingService = embeddingService;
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
        List<String> immutableSectionPath = List.copyOf(sectionPath);

        String headingPath = String.join(" / ", immutableSectionPath);
        String embeddingInput;
        if (immutableSectionPath.isEmpty()) {
            embeddingInput = page.title() + "\n\n" + text;
        } else if (Objects.equals(page.title(), immutableSectionPath.getFirst())) {
            embeddingInput = headingPath + "\n\n" + text;
        } else {
            embeddingInput = page.title() + "\n" + headingPath + "\n\n" + text;
        }

        List<Float> embedding = embeddingService.generateEmbeddings(embeddingInput);

        String trimmedSectionUrl = (sectionUrl == null) ? "" : sectionUrl.trim();
        String finalSectionUrl;
        if (trimmedSectionUrl.isEmpty()) {
            finalSectionUrl = null;
        } else if (trimmedSectionUrl.startsWith("#")) {
            finalSectionUrl = page.sourceUrl() + trimmedSectionUrl;
        } else {
            finalSectionUrl = trimmedSectionUrl;
        }

        String heading = immutableSectionPath.isEmpty()
                ? page.title()
                : immutableSectionPath.getLast();
        log.debug("Processing heading: {}", heading);

        String chunkId = generateChunkId(page.sourceUrl(), immutableSectionPath, text);

        return new SearchChunk(
                chunkId,
                sectionId,
                text,
                page.sourceUrl(),
                immutableSectionPath,
                finalSectionUrl,
                page.title(),
                embedding,
                List.copyOf(identifiers)
        );
    }

    private @NonNull SectionChunk buildSectionChunk(
            String sectionId,
            String sectionUrl,
            String heading,
            @NonNull List<String> sectionPath,
            @NonNull StringBuilder sectionContentBuffer,
            @NonNull List<SearchChunk> chunks
    ) {
        String contentHash = Utils.generateHash(sectionContentBuffer.toString().trim());

        return new SectionChunk(
                sectionId,
                sectionUrl,
                heading,
                List.copyOf(sectionPath),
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
            String heading = sectionPath.isEmpty()
                    ? page.title()
                    : sectionPath.getLast();

            sectionChunks.add(buildSectionChunk(
                    sectionId,
                    sectionUrl,
                    heading,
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
                currentSectionPath = List.copyOf(blockSectionPath);
                currentSectionId = generateSectionId(documentationPage.sourceUrl(), currentSectionPath);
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
            boolean sizeExceeded = (contentBuffer.length() + separatorLength + blockContent.length()) > MAX_CHUNK_SIZE;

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