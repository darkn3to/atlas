package com.dhruv.atlas.repository;

import com.dhruv.atlas.entity.PendingSectionOperation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.Set;

public interface PendingSectionOperationRepository extends JpaRepository<PendingSectionOperation, Long> {
    List<PendingSectionOperation> findByOutbox_Id(Long outboxId);

    @Modifying
    @Query("""
    DELETE FROM PendingSectionOperation p
    WHERE p.outbox.id = :outboxId
""")
    int deleteByOutbox_Id(@Param("outboxId") Long outboxId);

    @Query("""
    SELECT p
    FROM PendingSectionOperation p
    WHERE p.outbox.discoveredPage.id = :pageId
      AND p.section = :sectionId
      AND p.outbox.status = 'PENDING'
""")
    Optional<PendingSectionOperation> findPendingOperation(
            @Param("pageId") Long pageId,
            @Param("sectionId") String sectionId
    );

    @Query("""
    SELECT p.section
    FROM PendingSectionOperation p
    WHERE p.outbox.discoveredPage.id = :pageId
      AND p.outbox.status = 'PENDING'
      AND p.operationType = 'UPSERT'
""")
    Set<String> findPendingUpsertSectionIds(
            @Param("pageId") Long pageId
    );
}
