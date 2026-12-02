package com.opencrm.pricing.procedure;

import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.PricingProcedureReleasedEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static com.opencrm.pricing.procedure.ProcedureStageType.ADJUSTMENTS;
import static com.opencrm.pricing.procedure.ProcedureStageType.LIST_PRICE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-432 define and release pricing procedures")
class PricingProcedureServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-02T10:15:30Z");

    private final PricingProcedureRepository repository = mock(PricingProcedureRepository.class);
    private final OutboxEventPublisher publisher = mock(OutboxEventPublisher.class);
    private final PricingProcedureService service =
            new PricingProcedureService(repository, publisher, Clock.fixed(NOW, ZoneOffset.UTC));

    private static DefinePricingProcedureRequest request(ProcedureStageType... stages) {
        return new DefinePricingProcedureRequest("standard", " Standard ", List.of(stages));
    }

    private static PricingProcedure procedure(ProcedureStatus status) {
        return PricingProcedure.builder().id(7L).uuid("uuid-7").procedureKey("standard").versionNumber(2)
                .name("Standard").stages(List.of(LIST_PRICE, ADJUSTMENTS)).status(status).build();
    }

    @Test
    void defineRecordsTheNextDraftVersion() {
        when(repository.highestVersion("standard")).thenReturn(4);
        when(repository.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));

        PricingProcedureDto dto = service.define(request(LIST_PRICE, ADJUSTMENTS));

        assertThat(dto.versionNumber()).isEqualTo(5);
        assertThat(dto.name()).isEqualTo("Standard");
        assertThat(dto.status()).isEqualTo(ProcedureStatus.DRAFT);
        assertThat(dto.stages()).containsExactly(LIST_PRICE, ADJUSTMENTS);
        verifyNoInteractions(publisher);
    }

    @Test
    void defineRejectsInvalidStages() {
        assertThatThrownBy(() -> service.define(request(ADJUSTMENTS)))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo("PRICING_PROCEDURE_INVALID"));
        verifyNoInteractions(repository, publisher);
    }

    @Test
    void defineReportsAConcurrentVersionAsConflict() {
        when(repository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate"));

        assertThatThrownBy(() -> service.define(request(LIST_PRICE)))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getErrorCode()).isEqualTo("PRICING_PROCEDURE_VERSION_CONFLICT");
                    assertThat(error.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                });
    }

    @Test
    void releasePublishesPricingProcedureReleased() {
        PricingProcedure draft = procedure(ProcedureStatus.DRAFT);
        when(repository.findForRelease("standard", 2)).thenReturn(Optional.of(draft));
        when(repository.save(draft)).thenReturn(draft);

        PricingProcedureDto dto = service.release("standard", 2);

        assertThat(dto.status()).isEqualTo(ProcedureStatus.RELEASED);
        assertThat(dto.releasedAt()).isEqualTo(NOW);
        ArgumentCaptor<PricingProcedureReleasedEvent> event =
                ArgumentCaptor.forClass(PricingProcedureReleasedEvent.class);
        verify(publisher).publish(eq("PricingProcedure"), eq("uuid-7"),
                eq(EventContractRegistry.PRICING_PROCEDURE_RELEASED_V1), event.capture());
        assertThat(event.getValue()).isEqualTo(new PricingProcedureReleasedEvent(
                7L, "uuid-7", "standard", 2, List.of("LIST_PRICE", "ADJUSTMENTS"), NOW));
    }

    @Test
    void aReleasedVersionCannotBeReleasedAgain() {
        when(repository.findForRelease("standard", 2)).thenReturn(Optional.of(procedure(ProcedureStatus.RELEASED)));

        assertThatThrownBy(() -> service.release("standard", 2))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo("PRICING_PROCEDURE_ALREADY_RELEASED"));
        verifyNoInteractions(publisher);
    }

    @Test
    void unknownVersionsAreNotFound() {
        assertThatThrownBy(() -> service.release("standard", 9)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.get("standard", 9)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.getReleased("standard")).isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(publisher);
    }

    @Test
    void stageOrderSurvivesTheColumnConverter() {
        StageListConverter converter = new StageListConverter();
        List<ProcedureStageType> stages = List.of(LIST_PRICE, ADJUSTMENTS, ProcedureStageType.TIER_VOLUME);

        assertThat(converter.convertToEntityAttribute(converter.convertToDatabaseColumn(stages)))
                .containsExactlyElementsOf(stages);
    }
}
