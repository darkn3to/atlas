package com.dhruv.atlas.entity;

import java.time.OffsetDateTime;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "documentation_section")
public class DocumentationSection {
    @Id
    @Column(name = "id")
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "page_id", referencedColumnName = "id", nullable = false)
    private DiscoveredPage discoveredPage;

    @Column(name = "heading", nullable = false)
    private String heading;

    @Column(name = "section_url")
    private String sectionUrl;

    @Column(name = "content_hash", nullable = true)
    private String contentHash;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;
}