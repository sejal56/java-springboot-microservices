# Circuit Breaker and Retry with Fallback (Spring Boot)

## Purpose
A price API calls a downstream pricing service. When that service fails temporarily, the API retries. When it keeps failing, the API stops calling it and returns the last known price.

## Concept
- **Circuit breaker**, written by hand without a resilience library:
  - `CLOSED`: calls are allowed. Three consecutive transient failures open the circuit.
  - `OPEN`: calls fail immediately for 10 seconds.
  - `HALF_OPEN`: the next call after that period becomes the only probe. Success closes the circuit; failure opens it again.
- **Retry**: up to three attempts with exponential backoff (100 ms, 200 ms, capped at 2 seconds). Only `TransientServiceException` is retried. This example applies retries to read-only requests; retrying writes requires idempotency.
- **Fallback**: return the last cached price, or HTTP 503 if there is none.
- Unknown SKUs are not retried and do not count as circuit failures.

Stack: Java 21 and Spring Boot 3.5 Web.

**The pricing service is a local fake** (`PricingClient`). No external or paid API is used. Circuit state and cached prices are in memory.

## How to run
Requires JDK 21 and Maven 3.9+.

```bash
mvn spring-boot:run
```

In another terminal:

```bash
# Live price, also saved as the cached price
curl http://localhost:8082/api/prices/coffee

# Fail twice, then succeed: the third attempt returns the live price
curl -X PUT http://localhost:8082/api/demo/pricing -H 'Content-Type: application/json' -d '{"mode":"FLAKY"}'
curl http://localhost:8082/api/prices/coffee

# Outage: returns the cached price and opens the circuit
curl -X PUT http://localhost:8082/api/demo/pricing -H 'Content-Type: application/json' -d '{"mode":"DOWN"}'
curl http://localhost:8082/api/prices/coffee
curl http://localhost:8082/api/circuit

# No cached price: 503 Service Unavailable
curl -i http://localhost:8082/api/prices/tea

# Restore the service, wait 10 seconds, then send a recovery probe
curl -X PUT http://localhost:8082/api/demo/pricing -H 'Content-Type: application/json' -d '{"mode":"UP"}'
sleep 10
curl http://localhost:8082/api/prices/coffee
curl http://localhost:8082/api/circuit
```

Settings are in `src/main/resources/application.properties`.

## How to test
```bash
mvn test
```
