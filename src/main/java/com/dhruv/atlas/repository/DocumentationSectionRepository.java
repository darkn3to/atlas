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
    List<String> findSectionIdsByPageId(@Param("pageId") Long pageId);

    void deleteDocumentationSectionsByIdIn(List<String> sectionIds);
}
