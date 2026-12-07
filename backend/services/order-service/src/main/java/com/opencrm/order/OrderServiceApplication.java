package com.opencrm.order;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * DRG-994 / DRG-505 / DRG-464 (BC-08-00 / SAGA-01 / BC-08-01): order orchestration context (ADR-024, ADR-025 D-02).
 * Hosts the persisted Quote-to-Revenue process manager and {@code SubmitOrder}/{@code CancelOrder} handlers behind
 * {@code opencrm.saga.enabled=false}. Declares no REST controllers until DRG-507.
 */
@SpringBootApplication
@EntityScan(basePackages = {"com.opencrm.order", "com.opencrm.common.event"})
@EnableJpaRepositories(basePackages = {"com.opencrm.order", "com.opencrm.common.event"})
@EnableJpaAuditing
@EnableScheduling
public class OrderServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(OrderServiceApplication.class, args);
    }
}
