package com.example.outbox;

public record OutboxEvent(long seq, String eventId, String eventType, String payload,
                          boolean published, int failures, String lastError) {}
