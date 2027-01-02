package com.example.saga;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.example.saga.OrderRequest.Scenario;
import com.example.saga.SagaOrchestrator.Status;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class SagaTest {
    @Autowired MockMvc mvc;
    FakeServices.Orders orders;
    FakeServices.Payments payments;
    FakeServices.Inventory inventory;
    SagaOrchestrator saga;

    @BeforeEach
    void setUp() {
        orders = new FakeServices.Orders();
        payments = new FakeServices.Payments();
        inventory = new FakeServices.Inventory();
        saga = new SagaOrchestrator(orders, payments, inventory);
    }

    SagaOrchestrator.SagaView run(String sku, Scenario scenario) {
        return saga.start(new OrderRequest(sku, 2, scenario));
    }

    static List<String> compensated(SagaOrchestrator.SagaView view) {
        return view.history().stream().filter(h -> h.endsWith(": compensated"))
                .map(h -> h.substring(0, h.indexOf(':'))).toList();
    }

    @Test
    void completesAllSteps() {
        var v = run("coffee", null);
        assertEquals(Status.COMPLETED, v.status());
        assertEquals(Map.of("order", "CONFIRMED", "payment", "CHARGED", "inventory", "RESERVED"), v.services());
        assertEquals(98, inventory.stock().get("coffee"));
        assertEquals(4, v.history().size());
        assertNull(v.failedStep());
    }

    @Test
    void declinedPaymentCancelsOnlyTheOrder() {
        var v = run("coffee", Scenario.PAYMENT_DECLINED);
        assertEquals(Status.COMPENSATED, v.status());
        assertEquals("charge-payment", v.failedStep());
        assertEquals(List.of("create-order"), compensated(v));
        assertEquals(Map.of("order", "CANCELLED", "payment", "NONE", "inventory", "NONE"), v.services());
    }

    @Test
    void insufficientInventoryRefundsPaymentThenCancelsOrder() {
        var v = run("tea", Scenario.NONE);
        assertEquals(Status.COMPENSATED, v.status());
        assertEquals("reserve-inventory", v.failedStep());
        assertEquals(List.of("charge-payment", "create-order"), compensated(v));
        assertEquals(Map.of("order", "CANCELLED", "payment", "REFUNDED", "inventory", "NONE"), v.services());
    }

    @Test
    void confirmationFailureReleasesInventoryAndRefunds() {
        var v = run("coffee", Scenario.CONFIRMATION_FAILED);
        assertEquals(Status.COMPENSATED, v.status());
        assertEquals(List.of("reserve-inventory", "charge-payment", "create-order"), compensated(v));
        assertEquals(100, inventory.stock().get("coffee"));
        assertEquals(Map.of("order", "CANCELLED", "payment", "REFUNDED", "inventory", "RELEASED"), v.services());
    }

    @Test
    void lostPaymentResponseStillRefundsTheCharge() {
        var v = run("coffee", Scenario.PAYMENT_RESPONSE_LOST);
        assertEquals(Status.COMPENSATED, v.status());
        assertEquals("REFUNDED", v.services().get("payment"));
        assertEquals("NONE", v.services().get("inventory"));
    }

    @Test
    void transientCompensationFailureIsRetried() {
        var v = run("coffee", Scenario.REFUND_TRANSIENT);
        assertEquals(Status.COMPENSATED, v.status());
        assertEquals(2, payments.refundAttempts(v.id()));
        assertEquals("REFUNDED", v.services().get("payment"));
    }

    @Test
    void failedCompensationIsRecordedAndCanBeRetried() {
        var v = run("coffee", Scenario.REFUND_DOWN);
        assertEquals(Status.COMPENSATION_FAILED, v.status());
        assertEquals(List.of("charge-payment"), v.pendingCompensations());
        assertEquals("CHARGED", v.services().get("payment"));
        assertEquals("RELEASED", v.services().get("inventory"));
        assertEquals("CANCELLED", v.services().get("order"));
        assertEquals(Status.COMPENSATION_FAILED, saga.retryCompensation(v.id(), false).status());

        var retried = saga.retryCompensation(v.id(), true);
        assertEquals(Status.COMPENSATED, retried.status());
        assertTrue(retried.pendingCompensations().isEmpty());
        assertEquals("REFUNDED", retried.services().get("payment"));
        assertEquals(retried, saga.retryCompensation(v.id(), true));
    }

    @Test
    void compensationsAreIdempotent() {
        var v = run("coffee", Scenario.NONE);
        var c = new FakeServices.Context(v.id(), "coffee", 2, Scenario.NONE);
        inventory.release(c);
        inventory.release(c);
        assertEquals(100, inventory.stock().get("coffee"));

        var completed = run("coffee", Scenario.NONE);
        assertEquals(completed, saga.retryCompensation(completed.id(), true));
    }

    @Test
    void concurrentSagasDoNotOversellInventory() throws Exception {
        try (var pool = Executors.newFixedThreadPool(8)) {
            List<Callable<Status>> calls = IntStream.range(0, 20)
                    .<Callable<Status>>mapToObj(i -> () ->
                        saga.start(new OrderRequest("coffee", 10, null)).status())
                    .toList();
            var results = pool.invokeAll(calls);
            int completed = 0;
            for (var result : results) {
                if (result.get() == Status.COMPLETED) completed++;
                else assertEquals(Status.COMPENSATED, result.get());
            }
            assertEquals(10, completed);
            assertEquals(0, inventory.stock().get("coffee"));
        }
    }

    @Test
    void httpApiRunsAndReadsSagas() throws Exception {
        var result = mvc.perform(post("/api/sagas").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sku\":\"coffee\",\"quantity\":1}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andReturn();
        mvc.perform(get(result.getResponse().getHeader("Location")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.services.order").value("CONFIRMED"));

        mvc.perform(post("/api/sagas").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sku\":\"tea\",\"quantity\":1}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value("COMPENSATED"));

        var failed = mvc.perform(post("/api/sagas").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sku\":\"coffee\",\"quantity\":1,\"scenario\":\"REFUND_DOWN\"}"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.status").value("COMPENSATION_FAILED"))
                .andReturn();
        mvc.perform(post(failed.getResponse().getHeader("Location") + "/retry-compensation")
                        .param("restoreRefunds", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.services.payment").value("REFUNDED"));
        mvc.perform(get("/api/sagas/missing")).andExpect(status().isNotFound());
        mvc.perform(get("/api/inventory")).andExpect(status().isOk());
    }

    @Test
    void httpApiRejectsInvalidRequests() throws Exception {
        for (String body : List.of("{}", "{\"sku\":\"coffee\",\"quantity\":0}",
                "{\"sku\":\"unknown\",\"quantity\":1}",
                "{\"sku\":\"coffee\",\"quantity\":101}",
                "{\"sku\":\"coffee\",\"quantity\":1,\"scenario\":\"INVALID\"}")) {
            mvc.perform(post("/api/sagas").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
    }
}
