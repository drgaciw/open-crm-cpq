package com.opencrm.quote.lifecycle;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.client.PricingServiceClient;
import com.opencrm.security.test.TestCallers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * DRG-552 + DRG-553 unit proofs:
 * <ul>
 *   <li>{@code UPDATE} with {@code delta == 0} maps to {@code TERMS_AND_CONDITIONS} (OQ3/A5),
 *       preserving {@code CANCELLATION}, {@code DOWNSELL}, and {@code UPSELL}.</li>
 *   <li>{@code start + delta == end} is enforced for BOTH {@code DELTA} and {@code ABSOLUTE}
 *       (OQ2/A3), while {@code REPLACE} remains rejected ({@code VALIDATION_REJECTED}).</li>
 *   <li>Backdated {@code contractEffectiveDate < actionDate} without {@code backdatingReasonCode}
 *       fails closed with HTTP 422 {@code BACKDATING_REASON_REQUIRED} (DRG-553 A5/OQ-553-3).</li>
 *   <li>Derived {@code entitlementEffectiveDate} resolves {@code serviceActivationDate ?? contractEffectiveDate}
 *       (DRG-553 OQ-553-2).</li>
 * </ul>
 */
@Tag("unit")
@DisplayName("DRG-552 + DRG-553 LifecycleChange semantics, trigger dates, and backdating guard")
class LifecycleChangeSemanticsAndDatesTest {

    private static final String TENANT = "tenant-552";
    private static final String SUBSCRIPTION = "sub-552-1";
    private static final LocalDate ACTION_DATE = LocalDate.of(2026, 12, 10);
    private static final LocalDate EFFECTIVE_DATE = LocalDate.of(2026, 12, 10);
    private static final LocalDate PERIOD_END = LocalDate.of(2027, 12, 9);

    private final LifecycleChangeRepository changes = mock(LifecycleChangeRepository.class);
    private final LifecycleChangeAuditWriter audit = mock(LifecycleChangeAuditWriter.class);
    private final SubscriptionTargetReader subscriptions = mock(SubscriptionTargetReader.class);
    private final PricingServiceClient pricing = mock(PricingServiceClient.class);
    private final LifecycleCreateLock createLock = mock(LifecycleCreateLock.class);
    private final Map<UUID, LifecycleChange> stored = new HashMap<>();
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();

    @BeforeEach
    void setUp() {
        when(subscriptions.read(any())).thenAnswer(invocation ->
                new SubscriptionTarget(invocation.getArgument(0), "ACTIVE", 4L));
        when(changes.save(any())).thenAnswer(invocation -> {
            LifecycleChange change = invocation.getArgument(0);
            if (change.getVersion() == null) {
                change.setVersion(0L);
            }
            stored.put(change.getId(), change);
            return change;
        });
        when(changes.findByIdAndTid(any(), any())).thenAnswer(invocation -> {
            LifecycleChange change = stored.get(invocation.getArgument(0));
            if (change == null || !change.getTid().equals(invocation.getArgument(1))) {
                return Optional.empty();
            }
            return Optional.of(change);
        });
        when(changes.findByTidAndIdempotencyKey(any(), any())).thenAnswer(invocation -> stored.values().stream()
                .filter(change -> invocation.getArgument(0).equals(change.getTid()))
                .filter(change -> invocation.getArgument(1).equals(change.getIdempotencyKey()))
                .findFirst());
        LifecycleCallers.signIn("seller-552", TENANT, "CPQ.User");
    }

    @AfterEach
    void tearDown() {
        TestCallers.clear();
        stored.clear();
    }

    @Test
    @DisplayName("DRG-552 OQ3/A5: UPDATE delta=0 assigns TERMS_AND_CONDITIONS while keeping CANCELLATION/DOWNSELL/UPSELL")
    void updateZeroDeltaAssignsTermsAndConditions() {
        ChangeLineWrite termsOnly = ChangeLineWrite.builder()
                .actionCode("UPDATE")
                .quantitySemantics("DELTA")
                .targetSubscriptionId(SUBSCRIPTION)
                .observedCommercialRevision(4L)
                .startQty("10.0000")
                .deltaQty("0.0000")
                .endQty("10.0000")
                .effectiveFrom(EFFECTIVE_DATE)
                .effectiveTo(PERIOD_END)
                .productExternalId("sku-core")
                .build();
        ChangeLineWrite downsell = ChangeLineWrite.builder()
                .actionCode("UPDATE")
                .quantitySemantics("DELTA")
                .targetSubscriptionId(SUBSCRIPTION)
                .observedCommercialRevision(4L)
                .startQty("10.0000")
                .deltaQty("-2.0000")
                .endQty("8.0000")
                .effectiveFrom(EFFECTIVE_DATE)
                .effectiveTo(PERIOD_END)
                .productExternalId("sku-core")
                .build();
        ChangeLineWrite upsell = ChangeLineWrite.builder()
                .actionCode("UPDATE")
                .quantitySemantics("DELTA")
                .targetSubscriptionId(SUBSCRIPTION)
                .observedCommercialRevision(4L)
                .startQty("10.0000")
                .deltaQty("3.0000")
                .endQty("13.0000")
                .effectiveFrom(EFFECTIVE_DATE)
                .effectiveTo(PERIOD_END)
                .productExternalId("sku-core")
                .build();
        ChangeLineWrite cancel = ChangeLineWrite.builder()
                .actionCode("REMOVE")
                .quantitySemantics("DELTA")
                .targetSubscriptionId(SUBSCRIPTION)
                .observedCommercialRevision(4L)
                .startQty("10.0000")
                .deltaQty("-10.0000")
                .endQty("0.0000")
                .effectiveFrom(EFFECTIVE_DATE)
                .effectiveTo(PERIOD_END)
                .productExternalId("sku-core")
                .build();
        ChangeLineWrite add = ChangeLineWrite.builder()
                .actionCode("ADD")
                .quantitySemantics("ABSOLUTE")
                .startQty("0.0000")
                .deltaQty("5.0000")
                .endQty("5.0000")
                .effectiveFrom(EFFECTIVE_DATE)
                .effectiveTo(PERIOD_END)
                .productExternalId("sku-addon")
                .build();

        CreateLifecycleChangeRequest request = baseRequest(List.of(termsOnly, downsell, upsell, cancel, add));
        LifecycleChangeResponse created = service().create(request, null).body();
        LifecycleChange saved = stored.get(created.getId());

        assertThat(saved.getLines()).extracting(changeLine -> changeLine.getBusinessCategory())
                .containsExactly("TERMS_AND_CONDITIONS", "DOWNSELL", "UPSELL", "CANCELLATION", "UPSELL");
    }

    @Test
    @DisplayName("DRG-552 OQ2/A3: ABSOLUTE rejects start + delta != end, accepts valid equation, and keeps REPLACE rejected")
    void absoluteEnforcesEquationAndRejectsReplace() {
        CreateLifecycleChangeRequest mismatchedAbsolute = baseRequest(List.of(
                ChangeLineWrite.builder()
                        .actionCode("ADD")
                        .quantitySemantics("ABSOLUTE")
                        .startQty("2.0000")
                        .deltaQty("3.0000")
                        .endQty("10.0000")
                        .effectiveFrom(EFFECTIVE_DATE)
                        .effectiveTo(PERIOD_END)
                        .productExternalId("sku-addon")
                        .build()
        ));

        assertThatThrownBy(() -> service().create(mismatchedAbsolute, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo("VALIDATION_REJECTED");
                });
        assertThat(stored).isEmpty();

        CreateLifecycleChangeRequest replaceRequest = baseRequest(List.of(
                ChangeLineWrite.builder()
                        .actionCode("ADD")
                        .quantitySemantics("REPLACE")
                        .startQty("0.0000")
                        .deltaQty("5.0000")
                        .endQty("5.0000")
                        .effectiveFrom(EFFECTIVE_DATE)
                        .effectiveTo(PERIOD_END)
                        .productExternalId("sku-addon")
                        .build()
        ));

        assertThatThrownBy(() -> service().create(replaceRequest, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo("VALIDATION_REJECTED");
                });

        CreateLifecycleChangeRequest validAbsolute = baseRequest(List.of(
                ChangeLineWrite.builder()
                        .actionCode("ADD")
                        .quantitySemantics("ABSOLUTE")
                        .startQty("2.0000")
                        .deltaQty("3.0000")
                        .endQty("5.0000")
                        .effectiveFrom(EFFECTIVE_DATE)
                        .effectiveTo(PERIOD_END)
                        .productExternalId("sku-addon")
                        .build()
        ));

        LifecycleChangeResponse response = service().create(validAbsolute, null).body();
        assertThat(response.getLines()).singleElement()
                .satisfies(line -> {
                    assertThat(line.getQuantitySemantics()).isEqualTo("ABSOLUTE");
                    assertThat(line.getEndQty()).isEqualTo("5.0000");
                });
    }

    @Test
    @DisplayName("DRG-553 A5/OQ-553-3: contractEffectiveDate < actionDate without backdatingReasonCode fails closed 422 BACKDATING_REASON_REQUIRED")
    void backdatedWithoutReasonFailsClosed() {
        CreateLifecycleChangeRequest missingReason = baseRequest(List.of(validAddLine()));
        missingReason.setActionDate(LocalDate.of(2026, 12, 10));
        missingReason.setContractEffectiveDate(LocalDate.of(2026, 12, 1));
        missingReason.setBackdatingReasonCode(null);

        assertThatThrownBy(() -> service().create(missingReason, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo("BACKDATING_REASON_REQUIRED");
                });
        assertThat(stored).isEmpty();
        verify(audit, never()).record(any());

        CreateLifecycleChangeRequest blankReason = baseRequest(List.of(validAddLine()));
        blankReason.setActionDate(LocalDate.of(2026, 12, 10));
        blankReason.setContractEffectiveDate(LocalDate.of(2026, 12, 1));
        blankReason.setBackdatingReasonCode("   ");

        assertThatThrownBy(() -> service().create(blankReason, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo("BACKDATING_REASON_REQUIRED");
                });
        assertThat(stored).isEmpty();
    }

    @Test
    @DisplayName("DRG-553 A5/OQ-553-2: backdated change with reason succeeds and entitlementEffectiveDate resolves serviceActivationDate ?? contractEffectiveDate")
    void backdatedWithReasonAndEntitlementEffectiveDateFallback() {
        LocalDate effective = LocalDate.of(2026, 12, 1);
        LocalDate activation = LocalDate.of(2026, 12, 5);
        LocalDate acceptance = LocalDate.of(2026, 12, 8);

        CreateLifecycleChangeRequest withActivation = baseRequest(List.of(validAddLine()));
        withActivation.setActionDate(LocalDate.of(2026, 12, 10));
        withActivation.setContractEffectiveDate(effective);
        withActivation.setServiceActivationDate(activation);
        withActivation.setCustomerAcceptanceDate(acceptance);
        withActivation.setBackdatingReasonCode("  DELAYED_SIGNATURE  ");

        LifecycleChangeResponse res1 = service().create(withActivation, "idem-553-a").body();
        assertThat(res1.getContractEffectiveDate()).isEqualTo(effective);
        assertThat(res1.getServiceActivationDate()).isEqualTo(activation);
        assertThat(res1.getCustomerAcceptanceDate()).isEqualTo(acceptance);
        assertThat(res1.getEntitlementEffectiveDate()).isEqualTo(activation);
        assertThat(res1.getBackdatingReasonCode()).isEqualTo("DELAYED_SIGNATURE");

        // Changing trigger date under same idempotency key triggers 409 IDEMPOTENCY_CONFLICT
        CreateLifecycleChangeRequest changedActivation = baseRequest(List.of(validAddLine()));
        changedActivation.setActionDate(LocalDate.of(2026, 12, 10));
        changedActivation.setContractEffectiveDate(effective);
        changedActivation.setServiceActivationDate(activation.plusDays(1));
        changedActivation.setCustomerAcceptanceDate(acceptance);
        changedActivation.setBackdatingReasonCode("DELAYED_SIGNATURE");

        assertThatThrownBy(() -> service().create(changedActivation, "idem-553-a"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo("IDEMPOTENCY_CONFLICT");

        // Without serviceActivationDate, entitlementEffectiveDate falls back to contractEffectiveDate
        CreateLifecycleChangeRequest fallback = baseRequest(List.of(validAddLine()));
        fallback.setActionDate(LocalDate.of(2026, 12, 10));
        fallback.setContractEffectiveDate(LocalDate.of(2026, 12, 15));

        LifecycleChangeResponse res2 = service().create(fallback, "idem-553-b").body();
        assertThat(res2.getServiceActivationDate()).isNull();
        assertThat(res2.getCustomerAcceptanceDate()).isNull();
        assertThat(res2.getBackdatingReasonCode()).isNull();
        assertThat(res2.getEntitlementEffectiveDate()).isEqualTo(LocalDate.of(2026, 12, 15));
    }

    private LifecycleChangeService service() {
        return new LifecycleChangeService(changes, audit, subscriptions, pricing, json, createLock);
    }

    private static CreateLifecycleChangeRequest baseRequest(List<ChangeLineWrite> lines) {
        return CreateLifecycleChangeRequest.builder()
                .intent("AMEND")
                .initiationTrigger("MANUAL")
                .actionDate(ACTION_DATE)
                .contractEffectiveDate(EFFECTIVE_DATE)
                .contractId(UUID.fromString("11111111-2222-3333-4444-555555555555"))
                .currencyCode("USD")
                .outputMode("QUOTE")
                .lines(new ArrayList<>(lines))
                .build();
    }

    private static ChangeLineWrite validAddLine() {
        return ChangeLineWrite.builder()
                .actionCode("ADD")
                .quantitySemantics("ABSOLUTE")
                .startQty("0.0000")
                .deltaQty("4.0000")
                .endQty("4.0000")
                .effectiveFrom(EFFECTIVE_DATE)
                .effectiveTo(PERIOD_END)
                .productExternalId("sku-seat")
                .build();
    }
}
