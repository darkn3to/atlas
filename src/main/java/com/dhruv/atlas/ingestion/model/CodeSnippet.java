package com.dhruv.atlas.ingestion.model;

public record CodeSnippet(
        String language,
        String code,
        int index
) {}