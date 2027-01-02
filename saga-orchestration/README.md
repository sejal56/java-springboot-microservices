# Orchestrated Order Saga (Spring Boot)

## Purpose
Placing an order involves separate order, payment and inventory services. This project coordinates them so that a failure in one step undoes the work of the earlier steps.

## Concept
- A central **saga orchestrator** runs the steps in sequence: create a pending order, charge payment, reserve inventory, confirm the order.
- If a step fails, **compensating actions** run in reverse order: release inventory, refund payment, cancel the order.
- A definite rejection means the failed step changed nothing. An unknown outcome, such as a lost payment response, also compensates the failed step itself.
- Compensations are **idempotent** and retried up to three times. If a compensation keeps failing, the remaining steps are still compensated and the saga is recorded as `COMPENSATION_FAILED`. A retry endpoint reruns only the unfinished compensations.
- Each saga keeps a history of its steps.

Stack: Java 21 and Spring Boot 3.5 Web.

**The order, payment and inventory services are local fakes** in `FakeServices.java`. No external or paid API is used. State is in memory, and saga execution is serialized. A production orchestrator would persist saga state to recover after a crash.

## How to run
Requires JDK 21 and Maven 3.9+.

```bash
mvn spring-boot:run
```

In another terminal, starting from a fresh application:

```bash
base=http://localhost:8083

# Success: 201 Created, reserves 2 units of coffee
curl -s -X POST $base/api/sagas -H 'Content-Type: application/json' \
  -d '{"sku":"coffee","quantity":2}'

# Tea is out of stock: payment is refunded and the order is cancelled
curl -s -X POST $base/api/sagas -H 'Content-Type: application/json' \
  -d '{"sku":"tea","quantity":1}'

# Payment is declined: only the order is cancelled
curl -s -X POST $base/api/sagas -H 'Content-Type: application/json' \
  -d '{"sku":"coffee","quantity":1,"scenario":"PAYMENT_DECLINED"}'

# Final confirmation fails: all earlier steps are compensated
curl -s -X POST $base/api/sagas -H 'Content-Type: application/json' \
  -d '{"sku":"coffee","quantity":1,"scenario":"CONFIRMATION_FAILED"}'

# Refund keeps failing; then restore the fake refund service and retry
failed=$(curl -s -X POST $base/api/sagas -H 'Content-Type: application/json' \
  -d '{"sku":"coffee","quantity":1,"scenario":"REFUND_DOWN"}')
echo "$failed"
id=$(echo "$failed" | sed -E 's/.*"id":"([^"]+)".*/\1/')
curl -s "$base/api/sagas/$id"
curl -s -X POST "$base/api/sagas/$id/retry-compensation?restoreRefunds=true"

# Inventory: 98 coffee remaining
curl -s $base/api/inventory
```

Other `scenario` values: `INVENTORY_FAILED`, `PAYMENT_RESPONSE_LOST` and `REFUND_TRANSIENT`. Each unit costs 500 cents.

## How to test
```bash
mvn test
```
