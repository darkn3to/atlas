package com.dhruv.atlas.repository;

import com.dhruv.atlas.entity.DiscoveredPage;
import com.dhruv.atlas.entity.IngestionSource;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@Repository
public interface DiscoveredPageRepository extends JpaRepository<DiscoveredPage, Long> {
    Optional<DiscoveredPage> findBySourceAndUrl(IngestionSource src, String url);

    @Query(value = """
        SELECT url
        FROM discovered_page
        WHERE source_id = :sourceId
        """, nativeQuery = true)
    Set<String> findUrlsBySourceId(@Param("sourceId") int sourceId);

    @Query(value = """
        SELECT id
        FROM discovered_page
        WHERE source_id = :sourceId
          AND url IN (:deletedPageUrls)
        """, nativeQuery = true)
    List<Long> findIdsBySourceIdAndUrls(
            @Param("sourceId") Integer sourceId,
            @Param("deletedPageUrls") Collection<String> deletedPageUrls
    );

    @Modifying
    @Query(value = """
        DELETE FROM discovered_page
        WHERE id = :pageId
        """, nativeQuery = true)
    void deleteByPageId(@Param("pageId") Long pageId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
    SELECT p
    FROM DiscoveredPage p
    WHERE p.id = :pageId
""")
    Optional<DiscoveredPage> findByIdForUpdate(
            @Param("pageId") Long pageId
    );
}
