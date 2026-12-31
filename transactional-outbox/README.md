# Transactional Outbox (Spring Boot)

## Purpose
A hotel booking service must save a booking **and** publish a `BookingCreated` event. Writing to a database and a message broker separately can leave one done and the other missing (the dual-write problem). The transactional outbox is a common microservice pattern and interview topic.

## Concept
- The booking and an outbox event are inserted in **one database transaction**. If the event cannot be stored, the booking rolls back too.
- A **relay** reads unpublished events in order, publishes them, and marks them published. If the broker is down, events stay pending and later events wait.
- Delivery is **at-least-once**: if the broker receives an event but the acknowledgement is lost, the relay sends it again.
- The consumer remembers processed event IDs and **ignores duplicates**.

Stack: Java 21, Spring Boot 3.5 (Web, Validation, JDBC), H2 in-memory database.

**The broker and consumer are local in-memory simulations** (`LocalBroker`), with endpoints to simulate an outage or a lost acknowledgement. No Kafka or cloud service is used. The relay is triggered manually here and supports a single application instance; in production a scheduler or poller would run it.

## API
| Method | Path | Description |
|---|---|---|
| POST | `/api/bookings` | Create a booking and its outbox event |
| GET | `/api/bookings` | List bookings |
| GET | `/api/outbox` | List outbox events and their state |
| POST | `/api/outbox/publish` | Publish pending events (up to 100 per call) |
| GET | `/api/demo/broker` | Show simulated broker and consumer statistics |
| PUT | `/api/demo/broker` | Set mode: `UP`, `DOWN`, or `LOSE_NEXT_ACK` |

## How to run
Requires JDK 21 and Maven 3.9+.

```bash
mvn spring-boot:run
```

In another terminal:

```bash
# Simulate a broker outage, then create a booking: it is still saved
curl -X PUT http://localhost:8081/api/demo/broker -H 'Content-Type: application/json' -d '{"mode":"DOWN"}'
curl -X POST http://localhost:8081/api/bookings -H 'Content-Type: application/json' -d '{"room":"Deluxe","nights":2}'
curl http://localhost:8081/api/outbox

# Publishing fails; the event remains pending
curl -X POST http://localhost:8081/api/outbox/publish

# Recover, but lose the first acknowledgement
curl -X PUT http://localhost:8081/api/demo/broker -H 'Content-Type: application/json' -d '{"mode":"LOSE_NEXT_ACK"}'
curl -X POST http://localhost:8081/api/outbox/publish
curl -X POST http://localhost:8081/api/outbox/publish

# Two deliveries, one handled event, one duplicate ignored
curl http://localhost:8081/api/demo/broker
```

## How to test
```bash
mvn test
```
