package com.dhruv.atlas;

import com.dhruv.atlas.ingestion.SearchIndexService;
import com.dhruv.atlas.repository.ElasticSearchRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class ElasticsearchSearchTest {
    @Autowired
    private ElasticSearchRepository elasticsearchRepository;

    @Autowired
    private SearchIndexService searchIndexService;

    //@Test
    void shouldFindChunkIdsBySectionId() {

        String sectionId = "f0d15fd3191b9c03a1f8f9e37378732a505cb9c42790b809a714b49f2bed7461";

        List<String> chunkIds =
                elasticsearchRepository.findChunkIdsBySectionId(sectionId);

        System.out.println("Found chunks: " + chunkIds.size());
        chunkIds.forEach(System.out::println);

        assertNotNull(chunkIds);
        assertFalse(chunkIds.isEmpty());

        // Every Elasticsearch document ID should be unique.
        assertEquals(
                chunkIds.size(),
                new HashSet<>(chunkIds).size()
        );
    }
}