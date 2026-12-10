package com.dhruv.atlas;

import com.dhruv.atlas.exception.ApiExceptionHandler;
import com.dhruv.atlas.exception.SearchServiceException;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ApiExceptionHandlerTest {
    private final ApiExceptionHandler exceptionHandler = new ApiExceptionHandler();

    @Test
    void searchFailureReturnsUnderlyingExceptionMessage() {
        SearchServiceException exception = new SearchServiceException(
                "Unable to query Elasticsearch.",
                new IllegalStateException("Elasticsearch is unavailable.")
        );

        var response = exceptionHandler.handleSearchFailure(exception);

        assertEquals(503, response.getStatusCode().value());
        assertEquals(
                Map.of("error", "Elasticsearch is unavailable."),
                response.getBody()
        );
    }

    @Test
    void unexpectedFailureReturnsGenericServerError() {
        var response = exceptionHandler.handleUnexpectedFailure(
                new IllegalStateException("Internal implementation detail")
        );

        assertEquals(500, response.getStatusCode().value());
        assertEquals(Map.of("error", "Internal server error."), response.getBody());
    }
}
