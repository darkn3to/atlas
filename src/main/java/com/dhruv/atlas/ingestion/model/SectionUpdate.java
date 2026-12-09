package com.dhruv.atlas.ingestion.model;

public record SectionUpdate(
        String sectionId,
        String operationType,
        String heading,
        String sectionUrl,
        String contentHash
) {}
