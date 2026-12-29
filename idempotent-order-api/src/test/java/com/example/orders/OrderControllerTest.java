package com.example.orders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
class OrderControllerTest {

    private static final String BODY = """
            {"customerName":"Asha","product":"Keyboard","quantity":2,"unitPrice":49.50}
            """;

    @Autowired MockMvc mvc;
    @Autowired OrderRepository repository;
    @Autowired ObjectMapper mapper;

    @BeforeEach
    void clean() {
        repository.deleteAll();
    }

    @Test
    void createsOrderAndReturns201() throws Exception {
        mvc.perform(post("/api/orders").header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.total").value(99.00));
        assertThat(repository.count()).isEqualTo(1);
    }

    @Test
    void retryWithSameKeyReturnsSameOrderWithoutDuplicate() throws Exception {
        MvcResult first = mvc.perform(post("/api/orders").header("Idempotency-Key", "key-2")
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode firstJson = mapper.readTree(first.getResponse().getContentAsString());

        mvc.perform(post("/api/orders").header("Idempotency-Key", "key-2")
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.id").value(firstJson.get("id").asLong()));

        assertThat(repository.count()).isEqualTo(1);
    }

    @Test
    void sameKeyWithDifferentBodyIsRejected() throws Exception {
        mvc.perform(post("/api/orders").header("Idempotency-Key", "key-3")
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isCreated());

        String changed = BODY.replace("\"quantity\":2", "\"quantity\":5");
        mvc.perform(post("/api/orders").header("Idempotency-Key", "key-3")
                        .contentType(MediaType.APPLICATION_JSON).content(changed))
                .andExpect(status().isUnprocessableEntity());

        assertThat(repository.count()).isEqualTo(1);
    }

    @Test
    void missingIdempotencyKeyIsRejected() throws Exception {
        mvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isBadRequest());
        assertThat(repository.count()).isZero();
    }

    @Test
    void invalidBodyIsRejected() throws Exception {
        String invalid = """
                {"customerName":"","product":"Keyboard","quantity":0,"unitPrice":-1}
                """;
        mvc.perform(post("/api/orders").header("Idempotency-Key", "key-4")
                        .contentType(MediaType.APPLICATION_JSON).content(invalid))
                .andExpect(status().isBadRequest());
    }

    @Test
    void getOrderByIdAndUnknownId() throws Exception {
        MvcResult created = mvc.perform(post("/api/orders").header("Idempotency-Key", "key-5")
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andReturn();
        long id = mapper.readTree(created.getResponse().getContentAsString()).get("id").asLong();

        mvc.perform(get("/api/orders/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.product").value("Keyboard"));
        mvc.perform(get("/api/orders/999999")).andExpect(status().isNotFound());
    }
}
