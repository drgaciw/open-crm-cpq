package com.opencrm.pricing.contracted;

import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.ContractedPriceRecordedEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-436 record and get contracted prices")
class ContractedPriceServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-02T10:15:30.123456789Z");
    private static final LocalDate TODAY = LocalDate.parse("2026-12-02");
    private static final LocalDate FROM = LocalDate.parse("2026-01-01");
    private static final LocalDate TO = LocalDate.parse("2026-06-30");

    private final ContractedPriceRepository repository = mock(ContractedPriceRepository.class);
    private final CustomerRepository customers = mock(CustomerRepository.class);
    private final OutboxEventPublisher publisher = mock(OutboxEventPublisher.class);
    private final ContractedPriceService service =
            new ContractedPriceService(repository, customers, publisher, Clock.fixed(NOW, ZoneOffset.UTC));

    private static RecordContractedPriceRequest request(LocalDate from, LocalDate to) {
        return new RecordContractedPriceRequest("CUST-1", "SKU-1", "USD", new BigDecimal("12.5"), from, to, "AGR-9");
    }

    private static ContractedPrice price(LocalDate from, LocalDate to) {
        return ContractedPrice.builder().uuid("uuid-1").customerExternalId("CUST-1").productExternalId("SKU-1")
                .currencyCode("USD").unitPrice(new BigDecimal("12.500000")).validFrom(from).validTo(to)
                .recordedAt(NOW).build();
    }

    private void customerExists() {
        when(customers.findByExternalIdAndDeletedFalse("CUST-1")).thenReturn(Optional.of(mock(Customer.class)));
    }

    private void saveAssignsUuid() {
        when(repository.saveAndFlush(any())).thenAnswer(call -> {
            ContractedPrice saved = call.getArgument(0);
            saved.setUuid("uuid-1");
            return saved;
        });
    }

    @Test
    void recordStoresThePriceAndPublishesTheEvent() {
        customerExists();
        saveAssignsUuid();

        ContractedPriceDto dto = service.record(request(FROM, TO));

        Instant recordedAt = Instant.parse("2026-12-02T10:15:30.123456Z");
        assertThat(dto.id()).isEqualTo("uuid-1");
        assertThat(dto.unitPrice()).isEqualTo(new BigDecimal("12.500000"));
        assertThat(dto.recordedAt()).isEqualTo(recordedAt);

        ArgumentCaptor<Object> event = ArgumentCaptor.forClass(Object.class);
        verify(publisher).publish(eq("ContractedPrice"), eq("uuid-1"),
                eq(EventContractRegistry.CONTRACTED_PRICE_RECORDED_V1), event.capture());
        assertThat(event.getValue()).isEqualTo(new ContractedPriceRecordedEvent("uuid-1", "CUST-1", "SKU-1", "USD",
                new BigDecimal("12.500000"), FROM, TO, "AGR-9", recordedAt));
    }

    @Test
    void recordAcceptsASingleDayWindow() {
        customerExists();
        saveAssignsUuid();

        assertThat(service.record(request(FROM, FROM)).validTo()).isEqualTo(FROM);
    }

    @Test
    void recordRejectsAnInvertedWindow() {
        assertThatThrownBy(() -> service.record(request(TO, FROM)))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo("INVALID_CONTRACTED_PRICE"));
        verifyNoInteractions(repository, publisher);
    }

    @Test
    void recordRejectsAnUnknownCustomer() {
        when(customers.findByExternalIdAndDeletedFalse("CUST-1")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.record(request(FROM, TO))).isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(repository, publisher);
    }

    @Test
    void recordRejectsAWindowSharingABoundaryDay() {
        customerExists();
        when(repository.findLiveByKey("CUST-1", "SKU-1", "USD")).thenReturn(List.of(price(FROM, TO)));

        assertOverlap(request(TO, null));
        verify(repository, never()).saveAndFlush(any());
        verifyNoInteractions(publisher);
    }

    @Test
    void recordAllowsTheDayAfterAnExistingWindow() {
        customerExists();
        saveAssignsUuid();
        when(repository.findLiveByKey("CUST-1", "SKU-1", "USD")).thenReturn(List.of(price(FROM, TO)));

        assertThat(service.record(request(TO.plusDays(1), null)).validTo()).isNull();
    }

    @Test
    void recordMapsTheExclusionViolationToOverlap() {
        customerExists();
        when(repository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("could not execute",
                new RuntimeException("violates exclusion constraint \"contracted_prices_no_overlap\"")));

        assertOverlap(request(FROM, TO));
        verifyNoInteractions(publisher);
    }

    @Test
    void aConcurrentWriteDeadlockIsAConflictNotAServerError() {
        customerExists();
        when(repository.saveAndFlush(any())).thenThrow(new CannotAcquireLockException("deadlock detected"));

        assertThatThrownBy(() -> service.record(request(FROM, TO)))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo("CONTRACTED_PRICE_CONFLICT"));
        verifyNoInteractions(publisher);
    }

    @Test
    void recordDoesNotReportOtherIntegrityViolationsAsOverlap() {
        customerExists();
        DataIntegrityViolationException other = new DataIntegrityViolationException("duplicate uuid");
        when(repository.saveAndFlush(any())).thenThrow(other);

        assertThatThrownBy(() -> service.record(request(FROM, TO))).isSameAs(other);
        verifyNoInteractions(publisher);
    }

    @Test
    void getAndFindDefaultAsOfToTodayFromTheClock() {
        when(repository.findEffective("CUST-1", "SKU-1", "USD", TODAY))
                .thenReturn(Optional.of(price(FROM, null)));

        assertThat(service.get("CUST-1", "SKU-1", "USD", null).id()).isEqualTo("uuid-1");
        assertThat(service.find("CUST-1", "SKU-1", "USD", null)).isPresent();
    }

    @Test
    void getThrowsAndFindIsEmptyWhenThereIsNoPrice() {
        when(repository.findEffective("CUST-1", "SKU-1", "USD", FROM)).thenReturn(Optional.empty());

        assertThat(service.find("CUST-1", "SKU-1", "USD", FROM)).isEmpty();
        assertThatThrownBy(() -> service.get("CUST-1", "SKU-1", "USD", FROM))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    private void assertOverlap(RecordContractedPriceRequest request) {
        assertThatThrownBy(() -> service.record(request))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getErrorCode()).isEqualTo("CONTRACTED_PRICE_OVERLAP");
                    assertThat(error.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                });
    }
}
