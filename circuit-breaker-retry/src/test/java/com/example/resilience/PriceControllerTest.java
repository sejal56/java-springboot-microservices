package com.example.resilience;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {"resilience.backoff=0ms", "resilience.open-duration=200ms"})
@AutoConfigureMockMvc
class PriceControllerTest {
    @Autowired MockMvc mvc;
    @Autowired PricingClient client;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper json;

    private void mode(String mode) throws Exception {
        mvc.perform(put("/api/demo/pricing").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(java.util.Map.of("mode", mode))))
                .andExpect(status().isOk());
    }

    @Test
    void servesLiveCachedAndRecoveredPrices() throws Exception {
        mode("FLAKY");
        mvc.perform(get("/api/prices/coffee"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("LIVE"))
                .andExpect(jsonPath("$.attempts").value(3));

        int before = client.calls();
        mvc.perform(get("/api/prices/unknown")).andExpect(status().isNotFound());
        assertEquals(before + 1, client.calls());

        mode("DOWN");
        mvc.perform(get("/api/prices/coffee"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("CACHE"))
                .andExpect(jsonPath("$.price").value(4.50));
        mvc.perform(get("/api/circuit")).andExpect(jsonPath("$.state").value("OPEN"));

        before = client.calls();
        mvc.perform(get("/api/prices/tea")).andExpect(status().isServiceUnavailable());
        assertEquals(before, client.calls());

        mode("UP");
        Thread.sleep(250);
        mvc.perform(get("/api/prices/coffee"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("LIVE"));
        mvc.perform(get("/api/circuit")).andExpect(jsonPath("$.state").value("CLOSED"));

        mvc.perform(put("/api/demo/pricing").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
    }
}
