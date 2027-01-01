package com.example.resilience;

import java.math.BigDecimal;
import java.util.Map;

/** Local fake downstream pricing service. No external API is called. */
public class PricingClient {
    public enum Mode { UP, FLAKY, DOWN }

    private static final Map<String, BigDecimal> PRICES = Map.of(
            "coffee", new BigDecimal("4.50"),
            "tea", new BigDecimal("3.00"));

    private Mode mode = Mode.UP;
    private int calls;
    private int flakyRemaining;

    public synchronized BigDecimal price(String sku) {
        calls++;
        if (mode == Mode.DOWN) {
            throw new TransientServiceException("Pricing service is unavailable");
        }
        if (mode == Mode.FLAKY && flakyRemaining > 0) {
            flakyRemaining--;
            throw new TransientServiceException("Temporary pricing failure");
        }
        BigDecimal price = PRICES.get(sku);
        if (price == null) {
            throw new NotFoundException(sku);
        }
        return price;
    }

    public synchronized void setMode(Mode mode) {
        this.mode = mode;
        this.flakyRemaining = mode == Mode.FLAKY ? 2 : 0;
    }

    public synchronized int calls() {
        return calls;
    }

    public synchronized Mode mode() {
        return mode;
    }

    public synchronized void reset() {
        mode = Mode.UP;
        calls = 0;
        flakyRemaining = 0;
    }

    public static class NotFoundException extends RuntimeException {
        public NotFoundException(String sku) {
            super("Unknown SKU: " + sku);
        }
    }
}
