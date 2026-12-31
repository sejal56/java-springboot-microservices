package com.example.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BookingService {
    public record Booking(String id, String room, int nights) {}

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public BookingService(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    /** The booking and its event commit together or roll back together. */
    @Transactional
    public Booking create(String room, int nights) {
        Booking booking = new Booking(UUID.randomUUID().toString(), room, nights);
        jdbc.update("INSERT INTO bookings (id, room, nights) VALUES (?, ?, ?)",
                booking.id(), booking.room(), booking.nights());
        try {
            jdbc.update("INSERT INTO outbox_events (event_id, event_type, payload) VALUES (?, ?, ?)",
                    UUID.randomUUID().toString(), "BookingCreated", mapper.writeValueAsString(booking));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize booking event", e);
        }
        return booking;
    }
}
