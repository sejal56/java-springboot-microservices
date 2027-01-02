package com.example.saga;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class SagaController {
    private final SagaOrchestrator orchestrator;
    private final FakeServices.Inventory inventory;

    public SagaController(SagaOrchestrator orchestrator, FakeServices.Inventory inventory) {
        this.orchestrator = orchestrator;
        this.inventory = inventory;
    }

    @PostMapping("/sagas")
    public ResponseEntity<?> start(@RequestBody OrderRequest request) {
        if (request.sku() == null || !FakeServices.Inventory.SKUS.contains(request.sku())
                || request.quantity() == null || request.quantity() < 1 || request.quantity() > 100) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "sku must be coffee or tea and quantity must be between 1 and 100"));
        }
        var saga = orchestrator.start(request);
        HttpStatus status = switch (saga.status()) {
            case COMPLETED -> HttpStatus.CREATED;
            case COMPENSATED -> HttpStatus.CONFLICT;
            case COMPENSATION_FAILED -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
        return ResponseEntity.status(status)
                .header("Location", "/api/sagas/" + saga.id())
                .body(saga);
    }

    @GetMapping("/sagas/{id}")
    public ResponseEntity<?> get(@PathVariable("id") String id) {
        var saga = orchestrator.get(id);
        return saga == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(saga);
    }

    @PostMapping("/sagas/{id}/retry-compensation")
    public ResponseEntity<?> retry(@PathVariable("id") String id,
            @RequestParam(name = "restoreRefunds", defaultValue = "false") boolean restoreRefunds) {
        var saga = orchestrator.retryCompensation(id, restoreRefunds);
        if (saga == null) return ResponseEntity.notFound().build();
        return ResponseEntity.status(saga.status() == SagaOrchestrator.Status.COMPENSATION_FAILED
                ? HttpStatus.INTERNAL_SERVER_ERROR : HttpStatus.OK).body(saga);
    }

    @GetMapping("/inventory")
    public Map<String, Integer> inventory() {
        return inventory.stock();
    }
}
