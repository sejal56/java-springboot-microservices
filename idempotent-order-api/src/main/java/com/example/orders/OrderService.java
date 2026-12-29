package com.example.orders;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderService {

    /** Result of a create call: the order plus whether it was newly created or replayed. */
    public record Result(Order order, boolean replayed) {
    }

    private final OrderRepository repository;

    public OrderService(OrderRepository repository) {
        this.repository = repository;
    }

    /**
     * Creates an order once per idempotency key.
     * A retry with the same key and same body returns the original order.
     * The same key with a different body is rejected.
     */
    public Result create(String idempotencyKey, CreateOrderRequest request) {
        String fingerprint = fingerprint(request);

        Optional<Order> existing = repository.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            return replay(existing.get(), fingerprint);
        }

        Order order = new Order(request.customerName(), request.product(), request.quantity(),
                request.unitPrice(), idempotencyKey, fingerprint);
        try {
            return new Result(repository.saveAndFlush(order), false);
        } catch (DataIntegrityViolationException e) {
            // Two concurrent requests with the same key: the unique constraint lets only one win.
            Order winner = repository.findByIdempotencyKey(idempotencyKey).orElseThrow(() -> e);
            return replay(winner, fingerprint);
        }
    }

    @Transactional(readOnly = true)
    public Optional<Order> findById(long id) {
        return repository.findById(id);
    }

    private Result replay(Order existing, String fingerprint) {
        if (!existing.getRequestFingerprint().equals(fingerprint)) {
            throw new IdempotencyConflictException(
                    "Idempotency-Key was already used with a different request body");
        }
        return new Result(existing, true);
    }

    static String fingerprint(CreateOrderRequest r) {
        String canonical = String.join("|", r.customerName(), r.product(),
                String.valueOf(r.quantity()), r.unitPrice().stripTrailingZeros().toPlainString());
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
