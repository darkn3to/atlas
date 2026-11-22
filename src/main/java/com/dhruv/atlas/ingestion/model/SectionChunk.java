package com.dhruv.atlas.ingestion.model;

import java.util.List;

public record SectionChunk(
        String sectionUrl,
        List<String> sectionPath,
        String contentHash,
        List<SearchChunk> chunks
) {}
