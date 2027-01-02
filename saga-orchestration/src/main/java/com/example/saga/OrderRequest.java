package com.example.saga;

public record OrderRequest(String sku, Integer quantity, Scenario scenario) {
    public enum Scenario {
        NONE,
        PAYMENT_DECLINED,
        PAYMENT_RESPONSE_LOST,
        INVENTORY_FAILED,
        CONFIRMATION_FAILED,
        REFUND_TRANSIENT,
        REFUND_DOWN
    }

    Scenario effectiveScenario() {
        return scenario == null ? Scenario.NONE : scenario;
    }
}
