package com.dhruv.atlas.controller;
import com.dhruv.atlas.entity.IngestionSource;
import com.dhruv.atlas.ingestion.IngestionOrchestrator;
import com.dhruv.atlas.service.PersistenceService;
import com.dhruv.atlas.service.TransactionOutboxWorkerService;
import jakarta.validation.constraints.NotBlank;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

@Slf4j
@RestController
@RequestMapping("/ingest")
public class IngestionController {
    private final IngestionOrchestrator ingestionOrchestrator;

    private final PersistenceService persistenceService;

    private final TransactionOutboxWorkerService worker;

    public IngestionController(IngestionOrchestrator ingestionOrchestrator,
                               PersistenceService persistenceService, TransactionOutboxWorkerService worker) {
        this.ingestionOrchestrator = ingestionOrchestrator;
        this.persistenceService = persistenceService;
        this.worker = worker;
    }

    private final AtomicBoolean ingestionRunning = new AtomicBoolean(false);

    ExecutorService ingestionExecutor = Executors.newFixedThreadPool(1);

    @Scheduled(cron = "0 0 0 * * *")
    public ResponseEntity<String> ingest() {
        if (!ingestionRunning.compareAndSet(false, true)) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body("Ingestion is already running.");
        }

        try {
            ingestionExecutor.execute(() -> {
                try {
                    ingestionOrchestrator.ingest();
                } catch (Exception e) {
                    log.error("Ingestion failed", e);
                } finally {
                    ingestionRunning.set(false);
                }
            });
        } catch (RejectedExecutionException e) {
            ingestionRunning.set(false);
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .body("Ingestion executor is unavailable.");
        }

        return ResponseEntity.accepted().body("Ingestion started.");
    }

    @PostMapping("/test")
    public ResponseEntity<String> test() {
        ingestionOrchestrator.ingest();
        return ResponseEntity.ok("Documents ingested successfully. ");
    }

    @PostMapping("/initiate")
    public ResponseEntity<String> forceIngest() {
        ingestionOrchestrator.ingest();
        return ResponseEntity.ok("Documents ingested successfully. ");
    }

    @PostMapping("/write")
    public ResponseEntity<String> write() {
        for (int i=0; i<84; i++) worker.processNextJob();
        return ResponseEntity.ok("Documents ingested successfully. ");
    }

    @PostMapping("/register")
    public ResponseEntity<String> register(
            @RequestParam @NotBlank String name,
            @RequestParam @NotBlank String sourceType,
            @RequestParam @NotBlank String sourceUrl) {
        IngestionSource src = persistenceService.registerIngestionSource(
                name, sourceType, sourceUrl
        );
        if (src != null) {
            return ResponseEntity.ok("Ingestion Source registered successfully.");
        }

        return ResponseEntity.badRequest().body("Registration failed.");
    }
}