package com.dhruv.atlas.ingestion.model;

public record PendingChunk(
        String sectionId,
        String chunkId
) {}
