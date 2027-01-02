package com.example.saga;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** In-memory local fakes for the order, payment and inventory services. */
public final class FakeServices {
    private FakeServices() {}

    /** A definite rejection: the service made no change. */
    public static class Rejected extends RuntimeException {
        public Rejected(String message) { super(message); }
    }

    public record Context(String sagaId, String sku, int quantity, OrderRequest.Scenario scenario) {
        public int amountCents() { return quantity * 500; }
    }

    @Component
    public static class Orders {
        private final Map<String, String> orders = new HashMap<>();

        public synchronized void create(Context c) { orders.put(c.sagaId(), "PENDING"); }
        public synchronized void cancel(Context c) { orders.computeIfPresent(c.sagaId(), (k, v) -> "CANCELLED"); }

        public synchronized void confirm(Context c) {
            switch (c.scenario()) {
                case CONFIRMATION_FAILED, REFUND_TRANSIENT, REFUND_DOWN ->
                    throw new Rejected("Order confirmation rejected");
                default -> orders.put(c.sagaId(), "CONFIRMED");
            }
        }

        public synchronized String state(String id) { return orders.get(id); }
    }

    @Component
    public static class Payments {
        private final Map<String, Integer> charges = new HashMap<>();
        private final Map<String, String> states = new HashMap<>();
        private final Map<String, Integer> refundAttempts = new HashMap<>();
        private final Map<String, Boolean> refundsRestored = new HashMap<>();

        public synchronized void charge(Context c) {
            if (c.scenario() == OrderRequest.Scenario.PAYMENT_DECLINED)
                throw new Rejected("Payment declined");
            if (!states.containsKey(c.sagaId())) {
                charges.put(c.sagaId(), c.amountCents());
                states.put(c.sagaId(), "CHARGED");
            }
            if (c.scenario() == OrderRequest.Scenario.PAYMENT_RESPONSE_LOST)
                throw new IllegalStateException("Payment response lost after charging");
        }

        public synchronized void refund(Context c) {
            int attempt = refundAttempts.merge(c.sagaId(), 1, Integer::sum);
            if (c.scenario() == OrderRequest.Scenario.REFUND_TRANSIENT && attempt == 1)
                throw new IllegalStateException("Refund temporarily unavailable");
            if (c.scenario() == OrderRequest.Scenario.REFUND_DOWN
                    && !refundsRestored.getOrDefault(c.sagaId(), false))
                throw new IllegalStateException("Refund service unavailable");
            if ("CHARGED".equals(states.get(c.sagaId()))) {
                charges.remove(c.sagaId());
                states.put(c.sagaId(), "REFUNDED");
            }
        }

        public synchronized void restoreRefunds(String id) { refundsRestored.put(id, true); }
        public synchronized String state(String id) { return states.get(id); }
        public synchronized int refundAttempts(String id) { return refundAttempts.getOrDefault(id, 0); }
    }

    @Component
    public static class Inventory {
        public static final List<String> SKUS = List.of("coffee", "tea");
        private final Map<String, Integer> stock = new HashMap<>(Map.of("coffee", 100, "tea", 0));
        private final Map<String, Context> reservations = new HashMap<>();
        private final Map<String, String> states = new HashMap<>();

        public synchronized void reserve(Context c) {
            if (c.scenario() == OrderRequest.Scenario.INVENTORY_FAILED)
                throw new Rejected("Inventory rejected the reservation");
            int available = stock.getOrDefault(c.sku(), 0);
            if (available < c.quantity())
                throw new Rejected("Insufficient inventory for " + c.sku());
            stock.put(c.sku(), available - c.quantity());
            reservations.put(c.sagaId(), c);
            states.put(c.sagaId(), "RESERVED");
        }

        public synchronized void release(Context c) {
            Context reserved = reservations.remove(c.sagaId());
            if (reserved != null) {
                stock.merge(reserved.sku(), reserved.quantity(), Integer::sum);
                states.put(c.sagaId(), "RELEASED");
            }
        }

        public synchronized Map<String, Integer> stock() { return Map.copyOf(stock); }
        public synchronized String state(String id) { return states.get(id); }
    }
}
