package com.dhruv.atlas.entity;

import jakarta.persistence.*;
import lombok.*;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "pending_section_operation")
public class PendingSectionOperation {
    @Id
    @Column(name = "id")
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "outbox_id", referencedColumnName = "id", nullable = false)
    private Outbox outbox;

    @Column(name = "section_id", nullable = false)
    private String section;

    @Column(name = "operation_type", nullable = false, length = 20)
    private String operationType;

    @Column(name = "content_hash", nullable = false)
    private String contentHash;

    @Column(name = "heading", nullable = false)
    private String heading;

    @Column(name = "section_url", nullable = false)
    private String sectionUrl;
}