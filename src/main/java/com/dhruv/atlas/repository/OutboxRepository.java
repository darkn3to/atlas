package com.dhruv.atlas.repository;

import com.dhruv.atlas.entity.Outbox;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface OutboxRepository extends JpaRepository<Outbox, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints({
            @QueryHint(
                    name = "jakarta.persistence.lock.timeout",
                    value = "-2"
            )
    })
    @Query("""
        SELECT o
        FROM Outbox o
        WHERE o.status = 'PENDING'
          AND o.availableAt <= :now
          AND NOT EXISTS (
              SELECT 1
              FROM Outbox processing
              WHERE processing.discoveredPage.id = o.discoveredPage.id
                AND processing.status = 'PROCESSING'
          )
        ORDER BY o.createdAt
        """)
    Optional<Outbox> findPendingJobs(
            @Param("now") OffsetDateTime now,
            PageRequest pageRequest
    );

    @Modifying
    @Query("""
        DELETE FROM Outbox o
        WHERE o.id = :jobId
          AND o.claimToken = :claimToken
          AND o.status = 'PROCESSING'
    """)
    int deleteCompleted(
            @Param("jobId") Long jobId,
            @Param("claimToken") UUID claimToken
    );

    @Modifying
    @Query("""
        UPDATE Outbox o
        SET o.status = 'PENDING',
            o.lockedAt = NULL,
            o.claimToken = NULL,
            o.availableAt = :now
        WHERE o.status = 'PROCESSING'
            AND o.lockedAt < :staleThreshold
            AND o.failureRetries < 5
        """)
    int recoverJobs(
            @Param("staleThreshold") OffsetDateTime staleThreshold,
            @Param("now") OffsetDateTime now
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        SELECT o
        FROM Outbox o
        WHERE o.discoveredPage.id = :pageId
            AND o.status = 'PENDING'
    """)
    Optional<Outbox> findPendingJobForUpdate(
            @Param("pageId") Long pageId
    );
}
