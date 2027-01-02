package com.example.saga;

import com.example.saga.FakeServices.Context;
import com.example.saga.FakeServices.Rejected;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.stereotype.Service;

@Service
public class SagaOrchestrator {
    public enum Status { COMPLETED, COMPENSATED, COMPENSATION_FAILED }

    public record SagaView(String id, Status status, String failedStep, String error,
                           Map<String, String> services, List<String> history,
                           List<String> pendingCompensations) {}

    private record Step(String name, Consumer<Context> execute, Consumer<Context> compensate) {}

    private static final class Saga {
        final Context context;
        final List<String> history = new ArrayList<>();
        List<Step> pending = new ArrayList<>();
        Status status;
        String failedStep;
        String error;

        Saga(Context context) { this.context = context; }
    }

    private final FakeServices.Orders orders;
    private final FakeServices.Payments payments;
    private final FakeServices.Inventory inventory;
    private final List<Step> steps;
    private final Map<String, Saga> sagas = new HashMap<>();

    public SagaOrchestrator(FakeServices.Orders orders, FakeServices.Payments payments,
                            FakeServices.Inventory inventory) {
        this.orders = orders;
        this.payments = payments;
        this.inventory = inventory;
        this.steps = List.of(
            new Step("create-order", orders::create, orders::cancel),
            new Step("charge-payment", payments::charge, payments::refund),
            new Step("reserve-inventory", inventory::reserve, inventory::release),
            new Step("confirm-order", orders::confirm, c -> {})
        );
    }

    // The demo serializes saga execution; all state is kept in memory.
    public synchronized SagaView start(OrderRequest request) {
        Context context = new Context(UUID.randomUUID().toString(), request.sku(),
                request.quantity(), request.effectiveScenario());
        Saga saga = new Saga(context);
        sagas.put(context.sagaId(), saga);
        List<Step> undo = new ArrayList<>();

        for (Step step : steps) {
            try {
                step.execute().accept(context);
                undo.add(step);
                saga.history.add(step.name() + ": completed");
            } catch (RuntimeException e) {
                saga.failedStep = step.name();
                saga.error = e.getMessage();
                saga.history.add(step.name() + ": failed - " + e.getMessage());
                if (!(e instanceof Rejected)) {
                    // The outcome is unknown: the service may have applied the change.
                    undo.add(step);
                }
                break;
            }
        }

        if (saga.failedStep == null) {
            saga.status = Status.COMPLETED;
        } else {
            Collections.reverse(undo);
            compensate(saga, undo);
        }
        return view(saga);
    }

    private void compensate(Saga saga, List<Step> undo) {
        List<Step> failed = new ArrayList<>();
        for (Step step : undo) {
            boolean done = false;
            for (int attempt = 1; attempt <= 3 && !done; attempt++) {
                try {
                    step.compensate().accept(saga.context);
                    saga.history.add(step.name() + ": compensated");
                    done = true;
                } catch (RuntimeException e) {
                    saga.history.add(step.name() + ": compensation attempt " + attempt
                            + " failed - " + e.getMessage());
                }
            }
            if (!done) failed.add(step);
        }
        saga.pending = failed;
        saga.status = failed.isEmpty() ? Status.COMPENSATED : Status.COMPENSATION_FAILED;
    }

    public synchronized SagaView get(String id) {
        Saga saga = sagas.get(id);
        return saga == null ? null : view(saga);
    }

    public synchronized SagaView retryCompensation(String id, boolean restoreDemoRefunds) {
        Saga saga = sagas.get(id);
        if (saga == null) return null;
        if (saga.status == Status.COMPENSATION_FAILED) {
            if (restoreDemoRefunds) payments.restoreRefunds(id);
            compensate(saga, saga.pending);
        }
        return view(saga);
    }

    private SagaView view(Saga saga) {
        String id = saga.context.sagaId();
        Map<String, String> services = new java.util.LinkedHashMap<>();
        put(services, "order", orders.state(id));
        put(services, "payment", payments.state(id));
        put(services, "inventory", inventory.state(id));
        return new SagaView(id, saga.status, saga.failedStep, saga.error, services,
                List.copyOf(saga.history), saga.pending.stream().map(Step::name).toList());
    }

    private static void put(Map<String, String> map, String key, String value) {
        map.put(key, value == null ? "NONE" : value);
    }
}
