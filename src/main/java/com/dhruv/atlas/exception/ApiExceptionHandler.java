package com.dhruv.atlas.exception;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;

@Slf4j
@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> handleBadRequest(IllegalArgumentException exception) {
        log.warn("Invalid request: {}", exception.getMessage());
        String message = exception.getMessage();
        return ResponseEntity.badRequest()
                .body(Map.of("error", message == null ? "Invalid request." : message));
    }

    @ExceptionHandler(DocumentIngestionException.class)
    public ResponseEntity<Map<String, String>> handleIngestionFailure(
            DocumentIngestionException exception) {
        log.error("Document ingestion failed. ", exception);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Map.of("error", "Document ingestion failed. "));
    }

    @ExceptionHandler(SearchServiceException.class)
    public ResponseEntity<Map<String, String>> handleSearchFailure(SearchServiceException exception) {
        log.error("Search request failed", exception);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(Map.of("error", searchFailureMessage(exception)));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, String>> handleUnexpectedFailure(Exception exception) {
        log.error("Unexpected request failure", exception);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Map.of("error", "Internal server error."));
    }

    private String searchFailureMessage(SearchServiceException exception) {
        Throwable cause = exception;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }

        String message = cause.getMessage();
        return message == null || message.isBlank()
                ? "Search failed."
                : message;
    }
}
