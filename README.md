# java-springboot-microservices
Java and Spring Boot services exploring persistence, messaging, resilience, and API design.

## Projects

- [idempotent-order-api](idempotent-order-api/) - Spring Boot order API where an Idempotency-Key header makes retried POST requests safe from duplicates.
- [transactional-outbox](transactional-outbox/) - Spring Boot transactional outbox that saves bookings and events atomically, with at-least-once publishing and consumer deduplication (local fake broker).
- [circuit-breaker-retry](circuit-breaker-retry/) - Spring Boot circuit breaker written by hand, with retry backoff and cached fallback (local fake pricing service).
- [saga-orchestration](saga-orchestration/) - Spring Boot orchestrated order saga with payment and inventory steps and reverse-order compensating actions (local fake services).
