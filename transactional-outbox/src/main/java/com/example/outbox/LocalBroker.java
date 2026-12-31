package com.example.outbox;

import java.util.HashSet;
import java.util.Set;
import org.springframework.stereotype.Component;

/** In-memory stand-in for a message broker and a deduplicating consumer. */
@Component
public class LocalBroker {
    public enum Mode { UP, DOWN, LOSE_NEXT_ACK }

    public record Stats(Mode mode, int deliveries, int handledEvents, int duplicatesIgnored) {}

    private final Set<String> processed = new HashSet<>();
    private Mode mode = Mode.UP;
    private int deliveries;
    private int duplicates;

    public synchronized void setMode(Mode mode) {
        this.mode = mode;
    }

    public synchronized void publish(OutboxEvent event) {
        if (mode == Mode.DOWN) {
            throw new IllegalStateException("Simulated broker outage");
        }
        deliveries++;
        if (!processed.add(event.eventId())) {
            duplicates++;
        }
        if (mode == Mode.LOSE_NEXT_ACK) {
            mode = Mode.UP;
            throw new IllegalStateException("Simulated lost acknowledgement after delivery");
        }
    }

    public synchronized Stats stats() {
        return new Stats(mode, deliveries, processed.size(), duplicates);
    }

    synchronized void reset() {
        processed.clear();
        mode = Mode.UP;
        deliveries = 0;
        duplicates = 0;
    }
}
