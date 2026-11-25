package com.dhruv.atlas.repository;

import com.dhruv.atlas.entity.DocumentationSection;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface DocumentationSectionRepository extends JpaRepository<DocumentationSection, String> {
    @Query(
            value = """
        SELECT id
        FROM documentation_section
        WHERE page_id = :pageId
        """,
            nativeQuery = true
    )
    List<String> findSectionIdsByPageId(@Param("pageId") int pageId);

    /*@Query(value = """
        SELECT ds.id
        FROM documentation_section ds
        JOIN discovered_page dp ON dp.id = ds.page_id
        WHERE dp.source_id = :sourceId
          AND dp.url IN (:deletedPageUrls)
        """, nativeQuery = true)
    List<String> findSectionIdsByPageUrls(
            @Param("sourceId") Long sourceId,
            @Param("deletedPageUrls") Collection<String> deletedPageUrls
    );*/
}
