
package com.dhruv.atlas.entity;

import jakarta.persistence.*;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import lombok.*;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "outbox")
public class Outbox {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
            name = "page_id",
            referencedColumnName = "id",
            nullable = false
    )
    private DiscoveredPage discoveredPage;

    @Column(name = "event_type", nullable = false, length = 30)
    private String eventType;

    @Column(name = "target_content_hash", length = 64)
    private String targetContentHash;

    @Column(nullable = false, length = 20)
    private String status = "PENDING";

    @Column(name = "failure_retries", nullable = false)
    private int failureRetries = 0;

    @Column(name = "available_at", nullable = false)
    private OffsetDateTime availableAt;

    @Column(name = "locked_at")
    private OffsetDateTime lockedAt;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    @Column(name = "last_error")
    private String lastError;

    @Column(name = "claim_token")
    private UUID claimToken;

    @PrePersist
    public void prePersist() {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        if (availableAt == null) {
            availableAt = now;
        }

        if (createdAt == null) {
            createdAt = now;
        }
    }
}
