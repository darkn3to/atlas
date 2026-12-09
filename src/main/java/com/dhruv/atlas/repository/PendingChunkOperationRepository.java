package com.dhruv.atlas.repository;

import com.dhruv.atlas.entity.PendingChunkOperation;
import com.dhruv.atlas.entity.PendingSectionOperation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface PendingChunkOperationRepository extends JpaRepository<PendingChunkOperation, Long> {
    List<PendingChunkOperation> findByOutbox_Id(Long outboxId);

    @Modifying
    @Query("""
    DELETE FROM PendingChunkOperation p
    WHERE p.outbox.id = :outboxId
""")
    void deleteByOutbox_Id(@Param("outboxId") Long outboxId);
}
