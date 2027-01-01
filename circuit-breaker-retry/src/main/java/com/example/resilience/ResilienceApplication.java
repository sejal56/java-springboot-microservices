package com.example.resilience;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class ResilienceApplication {
    public static void main(String[] args) {
        SpringApplication.run(ResilienceApplication.class, args);
    }

    @Bean
    CircuitBreaker circuitBreaker(@Value("${resilience.failure-threshold}") int threshold,
                                  @Value("${resilience.open-duration}") Duration openDuration) {
        return new CircuitBreaker(threshold, openDuration, System::nanoTime);
    }

    @Bean
    ResilientExecutor resilientExecutor(CircuitBreaker breaker,
                                        @Value("${resilience.max-attempts}") int maxAttempts,
                                        @Value("${resilience.backoff}") Duration backoff) {
        return new ResilientExecutor(breaker, maxAttempts, backoff, duration -> Thread.sleep(duration));
    }

    @Bean
    PricingClient pricingClient() {
        return new PricingClient();
    }
}
