package com.opencrm.crm.architecture;

import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.EventContractRegistry.EventContract;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaFieldAccess;
import com.tngtech.archunit.core.domain.properties.HasAnnotations;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.annotation.KafkaListeners;

import java.util.Arrays;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;

@AnalyzeClasses(packages = "com.opencrm.crm", importOptions = ImportOption.DoNotIncludeTests.class)
class CrmEventSurfaceTest {

    @ArchTest
    static void crm_references_the_existing_event_contracts(JavaClasses classes) {
        // EventContract fields survive compilation. The common event fitness test also checks
        // that each published contract has a single emitter in its owning service.
        var contracts = StreamSupport.stream(classes.spliterator(), false)
                .flatMap(type -> type.getFieldAccessesFromSelf().stream())
                .filter(access -> access.getTargetOwner().getName().equals(EventContractRegistry.class.getName()))
                .filter(access -> access.getTarget().getRawType().getName().equals(EventContract.class.getName()))
                .map(JavaFieldAccess::getName)
                .distinct()
                .sorted()
                .toList();

        assertThat(contracts).containsExactly(
                "ACCOUNTS_MERGED_V1",
                "CONSENT_RECORDED_V1",
                "CONTACT_CREATED_V1",
                "DEAL_CLOSED_V1",
                "DEAL_CREATED_V1",
                "DEAL_REGISTERED_V1",
                "DEAL_STAGE_CHANGED_V1",
                "HIERARCHY_CHANGED_V1",
                "LEGAL_HOLD_PLACED_V1",
                "ORGANIZATION_CREATED_V1",
                "REGISTRATION_APPROVED_V1",
                "SOLUTION_DERIVED_V1",
                "TERRITORY_ASSIGNED_V1");
    }

    @ArchTest
    static void crm_consumes_the_existing_kafka_binding(JavaClasses classes) {
        var listeners = StreamSupport.stream(classes.spliterator(), false)
                .flatMap(type -> Stream.concat(
                        listenersOn(type),
                        type.getMethods().stream().flatMap(CrmEventSurfaceTest::listenersOn)))
                .toList();

        // Read the compiled annotation so loss of the binding fails even if the topic stays in source.
        assertThat(listeners).hasSize(2);
        assertThat(listeners)
                .flatExtracting(listener -> Arrays.asList(listener.topics()))
                .containsExactlyInAnyOrder(
                        "cpq.quote.status.accepted",
                        "cpq.contract.renewal-opportunity.created");
        assertThat(listeners).allSatisfy(listener -> {
            assertThat(listener.groupId()).isEqualTo("crm-service");
            assertThat(listener.topicPattern()).isEmpty();
            assertThat(listener.topicPartitions()).isEmpty();
        });
    }

    private static Stream<KafkaListener> listenersOn(HasAnnotations<?> owner) {
        return Stream.concat(
                owner.tryGetAnnotationOfType(KafkaListener.class).stream(),
                owner.tryGetAnnotationOfType(KafkaListeners.class).stream()
                        .flatMap(container -> Arrays.stream(container.value())));
    }
}
