package com.example.outbox;

import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class OutboxRelay {
    public record Result(int published, int pending, String error) {}

    private final JdbcTemplate jdbc;
    private final LocalBroker broker;

    public OutboxRelay(JdbcTemplate jdbc, LocalBroker broker) {
        this.jdbc = jdbc;
        this.broker = broker;
    }

    public List<OutboxEvent> events() {
        return jdbc.query(
                "SELECT seq, event_id, event_type, payload, published, failures, last_error FROM outbox_events ORDER BY seq",
                (rs, n) -> new OutboxEvent(rs.getLong("seq"), rs.getString("event_id"),
                        rs.getString("event_type"), rs.getString("payload"), rs.getBoolean("published"),
                        rs.getInt("failures"), rs.getString("last_error")));
    }

    /** Single-instance relay. Each update is autocommitted so progress survives later failures. */
    public synchronized Result publishPending() {
        List<OutboxEvent> batch = events().stream().filter(e -> !e.published()).limit(100).toList();
        int published = 0;
        String error = null;
        for (OutboxEvent event : batch) {
            try {
                broker.publish(event);
            } catch (RuntimeException e) {
                error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                if (error.length() > 500) {
                    error = error.substring(0, 500);
                }
                jdbc.update("UPDATE outbox_events SET failures = failures + 1, last_error = ? WHERE seq = ?",
                        error, event.seq());
                break; // Preserve order: do not publish later events before this one.
            }
            jdbc.update("UPDATE outbox_events SET published = TRUE, last_error = NULL WHERE seq = ?", event.seq());
            published++;
        }
        Integer pending = jdbc.queryForObject("SELECT COUNT(*) FROM outbox_events WHERE published = FALSE", Integer.class);
        return new Result(published, pending == null ? 0 : pending, error);
    }
}
