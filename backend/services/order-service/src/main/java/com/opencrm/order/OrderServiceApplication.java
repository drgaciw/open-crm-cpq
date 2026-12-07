package com.opencrm.order;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * DRG-994 / BC-08-00: the empty scaffold of the order orchestration context (ADR-024, ADR-025 D-02). Actuator only:
 * no controller, no consumer and no business logic. The Quote-to-Revenue saga (DRG-505) is added here later.
 */
@SpringBootApplication
public class OrderServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(OrderServiceApplication.class, args);
    }
}
