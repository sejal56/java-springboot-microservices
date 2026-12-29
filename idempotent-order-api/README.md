# Idempotent Order API (Spring Boot)

## Purpose
A small order REST API that shows how to make `POST` requests **idempotent**, so a client can safely retry after a network timeout without creating duplicate orders. This is a common interview topic and a real requirement in payment and order systems.

## Concept
- The client sends a unique `Idempotency-Key` header with each create request.
- The first request with a key creates the order and returns `201 Created`.
- A retry with the **same key and same body** returns the original order with `200 OK` and `Idempotent-Replayed: true`.
- The same key with a **different body** is rejected with `422 Unprocessable Entity`.
- A missing key returns `400 Bad Request`.
- The key has a unique database constraint, so even concurrent retries create only one order (the loser reads the winner's order).
- A SHA-256 fingerprint of the request body detects key reuse with different data.

Stack: Java 21, Spring Boot 3.5 (Web, Validation, Spring Data JPA), H2 in-memory database. No external services.

## API
| Method | Path | Description |
|---|---|---|
| POST | `/api/orders` | Create an order (requires `Idempotency-Key`) |
| GET | `/api/orders/{id}` | Fetch an order |

## How to run
Requires JDK 21 and Maven 3.9+.

```bash
mvn spring-boot:run
```

In another terminal:

```bash
# First call: 201 Created
curl -i -X POST http://localhost:8080/api/orders \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: abc-123' \
  -d '{"customerName":"Asha","product":"Keyboard","quantity":2,"unitPrice":49.50}'

# Retry with the same key: 200 OK, same order id, Idempotent-Replayed: true
curl -i -X POST http://localhost:8080/api/orders \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: abc-123' \
  -d '{"customerName":"Asha","product":"Keyboard","quantity":2,"unitPrice":49.50}'
```

## How to test
```bash
mvn test
```

The tests cover creation, replay, key reuse with a different body, missing key, validation errors, lookup, and 8 concurrent requests with the same key.
