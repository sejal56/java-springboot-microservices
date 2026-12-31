package com.example.outbox;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class OutboxTest {
    @Autowired MockMvc mvc;
    @Autowired BookingService bookings;
    @Autowired OutboxRelay relay;
    @Autowired LocalBroker broker;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM outbox_events");
        jdbc.update("DELETE FROM bookings");
        broker.reset();
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    @Test
    void createsBookingAndEventTogether() throws Exception {
        mvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"room\":\"Deluxe\",\"nights\":2}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.room").value("Deluxe"));
        assertEquals(1, count("bookings"));
        OutboxEvent event = relay.events().get(0);
        assertEquals("BookingCreated", event.eventType());
        assertTrue(event.payload().contains("Deluxe"));
        assertFalse(event.published());
        assertEquals(0, broker.stats().deliveries());
    }

    @Test
    void rollsBackBookingWhenOutboxInsertFails() {
        jdbc.execute("ALTER TABLE outbox_events ADD CONSTRAINT simulated_failure CHECK (event_type <> 'BookingCreated')");
        try {
            assertThrows(DataAccessException.class, () -> bookings.create("Deluxe", 2));
            assertEquals(0, count("bookings"));
            assertEquals(0, count("outbox_events"));
        } finally {
            jdbc.execute("ALTER TABLE outbox_events DROP CONSTRAINT simulated_failure");
        }
    }

    @Test
    void rejectsInvalidRequests() throws Exception {
        mvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"room\":\"\",\"nights\":0}"))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/demo/broker").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        assertEquals(0, count("bookings"));
        assertEquals(0, count("outbox_events"));
    }

    @Test
    void publishesPendingEventsOnlyOnce() {
        bookings.create("Deluxe", 2);
        bookings.create("Suite", 1);
        assertEquals(new OutboxRelay.Result(2, 0, null), relay.publishPending());
        assertEquals(new OutboxRelay.Result(0, 0, null), relay.publishPending());
        assertEquals(2, broker.stats().handledEvents());
        assertTrue(relay.events().stream().allMatch(OutboxEvent::published));
    }

    @Test
    void keepsEventsDuringOutageAndPublishesAfterRecovery() throws Exception {
        mvc.perform(put("/api/demo/broker").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"DOWN\"}"))
                .andExpect(status().isOk());
        bookings.create("Deluxe", 2);
        bookings.create("Suite", 1);

        OutboxRelay.Result failed = relay.publishPending();
        assertEquals(0, failed.published());
        assertEquals(2, failed.pending());
        assertEquals(2, count("bookings"));
        List<OutboxEvent> events = relay.events();
        assertEquals(1, events.get(0).failures());
        assertEquals(0, events.get(1).failures()); // Later events wait, preserving order.

        broker.setMode(LocalBroker.Mode.UP);
        assertEquals(new OutboxRelay.Result(2, 0, null), relay.publishPending());
        assertNull(relay.events().get(0).lastError());
    }

    @Test
    void consumerIgnoresDuplicateAfterLostAcknowledgement() {
        bookings.create("Deluxe", 2);
        broker.setMode(LocalBroker.Mode.LOSE_NEXT_ACK);

        assertEquals(1, relay.publishPending().pending());
        assertEquals(1, broker.stats().handledEvents());

        assertEquals(0, relay.publishPending().pending());
        assertEquals(2, broker.stats().deliveries());
        assertEquals(1, broker.stats().handledEvents());
        assertEquals(1, broker.stats().duplicatesIgnored());
    }

    @Test
    void concurrentRelaysDoNotPublishTheSameEventTwice() throws Exception {
        for (int i = 0; i < 20; i++) {
            bookings.create("Room " + i, 1);
        }
        try (ExecutorService pool = Executors.newFixedThreadPool(4)) {
            List<Future<OutboxRelay.Result>> results = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                results.add(pool.submit(relay::publishPending));
            }
            int total = 0;
            for (Future<OutboxRelay.Result> result : results) {
                total += result.get().published();
            }
            assertEquals(20, total);
        }
        assertEquals(20, broker.stats().deliveries());
    }
}
