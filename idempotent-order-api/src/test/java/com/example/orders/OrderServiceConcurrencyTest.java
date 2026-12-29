package com.example.orders;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class OrderServiceConcurrencyTest {

    @Autowired OrderService service;
    @Autowired OrderRepository repository;

    @Test
    void concurrentRequestsWithSameKeyCreateOnlyOneOrder() throws Exception {
        repository.deleteAll();
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        Set<Long> ids = ConcurrentHashMap.newKeySet();
        CreateOrderRequest request = new CreateOrderRequest("Ravi", "Mouse", 1, new BigDecimal("19.99"));

        for (int i = 0; i < threads; i++) {
            pool.submit(() -> {
                start.await();
                ids.add(service.create("concurrent-key", request).order().getId());
                return null;
            });
        }
        start.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();

        assertThat(ids).hasSize(1);
        assertThat(repository.count()).isEqualTo(1);
    }
}
