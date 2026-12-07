package com.opencrm.order.saga;

import com.opencrm.order.saga.model.Q2rSagaDefinition;
import com.opencrm.order.saga.model.Q2rSagaStep;
import com.opencrm.order.saga.model.SagaStepDefinition;
import com.opencrm.order.saga.model.StepClass;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * ADR-025 & ADR-027 architectural fitness functions:
 * <ul>
 *   <li>No Flyway migration outside {@code order-service} may declare {@code saga_instance} or {@code saga_step_log}.</li>
 *   <li>Every saga step declares an ADR-027 {@link StepClass}, and every {@link StepClass#COMPENSATABLE} step declares
 *       a non-blank compensation command.</li>
 *   <li>No {@link StepClass#COMPENSATABLE} step may appear after a {@link StepClass#PIVOT} step.</li>
 * </ul>
 */
@DisplayName("ADR-025 / ADR-027: saga schema placement and step-class fitness functions")
class SagaArchitectureFitnessTest {

    @Test
    @DisplayName("saga_instance and saga_step_log appear ONLY in order-service Flyway migrations (ADR-025)")
    void sagaTablesAppearOnlyInOrderServiceMigrations() throws IOException {
        Path servicesDir = locateServicesDir();
        List<String> violations = new ArrayList<>();
        boolean foundInstanceInOrderService = false;
        boolean foundStepLogInOrderService = false;

        try (Stream<Path> serviceDirs = Files.list(servicesDir)) {
            for (Path serviceDir : serviceDirs.filter(Files::isDirectory).sorted().toList()) {
                String serviceName = serviceDir.getFileName().toString();
                Path migrationsDir = serviceDir.resolve("src/main/resources/db/migration");
                if (!Files.isDirectory(migrationsDir)) {
                    continue;
                }
                try (Stream<Path> files = Files.walk(migrationsDir)) {
                    for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
                        String sql = Files.readString(file, StandardCharsets.UTF_8);
                        boolean hasInstance = sql.contains("saga_instance");
                        boolean hasStepLog = sql.contains("saga_step_log");
                        if ("order-service".equals(serviceName)) {
                            foundInstanceInOrderService |= hasInstance;
                            foundStepLogInOrderService |= hasStepLog;
                        } else if (hasInstance || hasStepLog) {
                            violations.add(servicesDir.relativize(file).toString());
                        }
                    }
                }
            }
        }

        assertThat(foundInstanceInOrderService)
                .as("order-service migrations must declare saga_instance")
                .isTrue();
        assertThat(foundStepLogInOrderService)
                .as("order-service migrations must declare saga_step_log")
                .isTrue();
        assertThat(violations)
                .as("saga_instance and saga_step_log are forbidden outside order-service (ADR-025)")
                .isEmpty();
    }

    @Test
    @DisplayName("every Q2R saga step declares a StepClass and every COMPENSATABLE step declares a compensation command")
    void q2rStepsSatisfyAdr027Invariants() {
        List<Q2rSagaStep> steps = Q2rSagaDefinition.steps();
        assertThat(steps).containsExactly(
                Q2rSagaStep.CREATE_CONTRACT,
                Q2rSagaStep.SUBMIT_ORDER,
                Q2rSagaStep.CREATE_BILLING_SCHEDULE,
                Q2rSagaStep.IDENTIFY_OBLIGATIONS
        );
        Q2rSagaDefinition.validateStepDefinitions(steps);

        assertThat(Q2rSagaStep.CREATE_CONTRACT.stepClass()).isEqualTo(StepClass.COMPENSATABLE);
        assertThat(Q2rSagaStep.CREATE_CONTRACT.compensationCommand()).isEqualTo("VOID_CONTRACT");
        assertThat(Q2rSagaStep.CREATE_CONTRACT.conditional()).isTrue();

        assertThat(Q2rSagaStep.SUBMIT_ORDER.stepClass()).isEqualTo(StepClass.COMPENSATABLE);
        assertThat(Q2rSagaStep.SUBMIT_ORDER.compensationCommand()).isEqualTo("CANCEL_ORDER");

        assertThat(Q2rSagaStep.CREATE_BILLING_SCHEDULE.stepClass()).isEqualTo(StepClass.PIVOT);
        assertThat(Q2rSagaStep.CREATE_BILLING_SCHEDULE.compensationCommand()).isNull();

        assertThat(Q2rSagaStep.IDENTIFY_OBLIGATIONS.stepClass()).isEqualTo(StepClass.RETRIABLE);
        assertThat(Q2rSagaStep.IDENTIFY_OBLIGATIONS.compensationCommand()).isNull();
    }

    @Test
    @DisplayName("validator fails when any step lacks a StepClass or a COMPENSATABLE step lacks a compensation command")
    void validatorRejectsInvalidStepDefinitions() {
        SagaStepDefinition missingClass = new StubStep("BROKEN_STEP", null, "DO_IT", null, false);
        assertThatThrownBy(() -> Q2rSagaDefinition.validateStepDefinitions(List.of(missingClass)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("StepClass");

        SagaStepDefinition missingCompensation = new StubStep("NO_UNDO", StepClass.COMPENSATABLE, "DO_IT", "  ", false);
        assertThatThrownBy(() -> Q2rSagaDefinition.validateStepDefinitions(List.of(missingCompensation)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("compensation command");

        SagaStepDefinition pivot = new StubStep("PIVOT_STEP", StepClass.PIVOT, "COMMIT", null, false);
        SagaStepDefinition compensatableAfterPivot = new StubStep("LATE_COMP", StepClass.COMPENSATABLE, "LATE", "UNDO", false);
        assertThatThrownBy(() -> Q2rSagaDefinition.validateStepDefinitions(List.of(pivot, compensatableAfterPivot)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("after a PIVOT");
    }

    private static Path locateServicesDir() {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null) {
            Path services = dir.resolve("services");
            if (Files.isDirectory(services) && Files.isDirectory(services.resolve("order-service"))) {
                return services;
            }
            dir = dir.getParent();
        }
        throw new IllegalStateException("backend/services not found above " + Path.of("").toAbsolutePath());
    }

    private record StubStep(
            String stepName,
            StepClass stepClass,
            String forwardCommand,
            String compensationCommand,
            boolean conditional
    ) implements SagaStepDefinition {
    }
}
