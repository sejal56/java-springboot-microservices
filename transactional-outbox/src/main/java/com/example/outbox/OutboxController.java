package com.example.outbox;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class OutboxController {
    public record CreateBooking(@NotBlank @Size(max = 50) String room,
                                @NotNull @Min(1) @Max(30) Integer nights) {}
    public record BrokerMode(@NotNull LocalBroker.Mode mode) {}

    private final BookingService bookings;
    private final OutboxRelay relay;
    private final LocalBroker broker;
    private final JdbcTemplate jdbc;

    public OutboxController(BookingService bookings, OutboxRelay relay, LocalBroker broker, JdbcTemplate jdbc) {
        this.bookings = bookings;
        this.relay = relay;
        this.broker = broker;
        this.jdbc = jdbc;
    }

    @PostMapping("/bookings")
    @ResponseStatus(HttpStatus.CREATED)
    public BookingService.Booking create(@Valid @RequestBody CreateBooking request) {
        return bookings.create(request.room(), request.nights());
    }

    @GetMapping("/bookings")
    public List<BookingService.Booking> list() {
        return jdbc.query("SELECT id, room, nights FROM bookings ORDER BY id",
                (rs, n) -> new BookingService.Booking(rs.getString("id"), rs.getString("room"), rs.getInt("nights")));
    }

    @GetMapping("/outbox")
    public List<OutboxEvent> outbox() {
        return relay.events();
    }

    @PostMapping("/outbox/publish")
    public OutboxRelay.Result publish() {
        return relay.publishPending();
    }

    @GetMapping("/demo/broker")
    public LocalBroker.Stats broker() {
        return broker.stats();
    }

    @PutMapping("/demo/broker")
    public LocalBroker.Stats setBroker(@Valid @RequestBody BrokerMode request) {
        broker.setMode(request.mode());
        return broker.stats();
    }
}
