package com.example.resilience;

import java.math.BigDecimal;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PriceController {
    public record Price(String sku, BigDecimal price, String source) {}
    public record PriceResponse(String sku, BigDecimal price, String source, int attempts, String reason) {}
    public record ModeRequest(PricingClient.Mode mode) {}

    private final ResilientExecutor executor;
    private final PricingClient client;
    private final Map<String, BigDecimal> lastPrices = new ConcurrentHashMap<>();

    public PriceController(ResilientExecutor executor, PricingClient client) {
        this.executor = executor;
        this.client = client;
    }

    @GetMapping("/api/prices/{sku}")
    public ResponseEntity<?> price(@PathVariable String sku) {
        var result = executor.execute(
                () -> {
                    BigDecimal value = client.price(sku);
                    lastPrices.put(sku, value);
                    return new Price(sku, value, "LIVE");
                },
                reason -> {
                    BigDecimal cached = lastPrices.get(sku);
                    return new Price(sku, cached, cached == null ? "UNAVAILABLE" : "CACHE");
                });
        Price value = result.value();
        if (value.price() == null) {
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                    HttpStatus.SERVICE_UNAVAILABLE, "Pricing service unavailable and no cached price exists");
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(problem);
        }
        return ResponseEntity.ok(new PriceResponse(
                sku, value.price(), value.source(), result.attempts(), result.reason()));
    }

    @GetMapping("/api/circuit")
    public Map<String, Object> circuit() {
        return Map.of(
                "state", executor.breaker().state(),
                "downstreamMode", client.mode(),
                "downstreamCalls", client.calls());
    }

    @PutMapping("/api/demo/pricing")
    public ResponseEntity<?> setMode(@RequestBody ModeRequest request) {
        if (request.mode() == null) {
            return ResponseEntity.badRequest().body(
                    ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "mode is required: UP, FLAKY or DOWN"));
        }
        client.setMode(request.mode());
        return ResponseEntity.ok(circuit());
    }

    @ExceptionHandler(PricingClient.NotFoundException.class)
    ProblemDetail notFound(PricingClient.NotFoundException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
    }
}
