package com.opencrm.quote.lifecycle;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.client.ContinuationEvaluationView;
import com.opencrm.quote.client.PricingServiceClient;
import com.opencrm.quote.quote.QuoteContinuationRequest;
import com.opencrm.security.test.TestCallers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import static org.mockito.Mockito.when;

/**
 * DRG-548 unit tests for {@link LifecycleIntentMapper} and {@link LifecycleChangeService}
 * canonical 9-intent normalization, continuation operation mapping, code-only {@code PolicySlot}
 * lookup (Adopted E3), and {@code AMEND}/{@code RENEW} slice allow-list enforcement.
 */
@Tag("unit")
@DisplayName("DRG-548 LifecycleIntentMapper and LifecycleChangeService intent allow-list")
class LifecycleIntentMapperAndServiceTest {

    private static final String TENANT = "tenant-548";
    private static final LocalDate FROM = LocalDate.parse("2026-11-01");
    private static final LocalDate TO = LocalDate.parse("2027-10-31");
    private static final String SUBSCRIPTION = "9c0e1f22-7a11-4d33-8b44-1e2f3a4b5c6d";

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
        when(changes.advanceVersion(any(), any(), any(Long.class))).thenAnswer(invocation -> {
            LifecycleChange change = stored.get(invocation.getArgument(0));
            Long expected = invocation.getArgument(2);
            if (change == null || !change.getTid().equals(invocation.getArgument(1)) || !expected.equals(change.getVersion())) {
                return 0;
            }
            change.setVersion(expected + 1);
            return 1;
        });
        when(changes.findByTidAndIdempotencyKey(any(), any())).thenReturn(Optional.empty());
    }

    @AfterEach
    void tearDown() {
        TestCallers.clear();
        stored.clear();
    }

    @Test
    void continuationOperationsMapToCanonicalAmendAndRenewWithoutInventingExtendOrExpand() {
        assertThat(LifecycleIntentMapper.fromContinuationOperation(QuoteContinuationRequest.Operation.AMENDMENT))
                .isEqualTo("AMEND");
        assertThat(LifecycleIntentMapper.fromContinuationOperation(QuoteContinuationRequest.Operation.EXPANSION))
                .isEqualTo("AMEND");
        assertThat(LifecycleIntentMapper.fromContinuationOperation(QuoteContinuationRequest.Operation.RENEWAL))
                .isEqualTo("RENEW");
        assertThat(LifecycleIntentMapper.fromContinuationOperation(QuoteContinuationRequest.Operation.EXTENSION))
                .isEqualTo("RENEW");
        assertThatThrownBy(() -> LifecycleIntentMapper.fromContinuationOperation(null))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", "INTENT_NOT_SUPPORTED_IN_SLICE");
    }

    @ParameterizedTest
    @ValueSource(strings = {"RENEW", "AMEND", "CANCEL", "SUSPEND", "RESUME", "TRANSFER", "CONVERT", "TRUE_UP", "RESTRUCTURE"})
    void normalizeCanonicalAcceptsAllNineCanonicalTokens(String token) {
        assertThat(LifecycleIntentMapper.normalizeCanonical(token)).isEqualTo(token);
        assertThat(LifecycleIntentMapper.normalizeCanonical("  " + token.toLowerCase() + "  ")).isEqualTo(token);
    }

    @ParameterizedTest
    @ValueSource(strings = {"EXTEND", "EXPAND", "EXTENSION", "EXPANSION", "RENEWAL", "AMENDMENT", "UNKNOWN", "", "   "})
    void normalizeCanonicalRejectsLegacyAndUnknownTokens(String invalidToken) {
        assertThatThrownBy(() -> LifecycleIntentMapper.normalizeCanonical(invalidToken))
                .isInstanceOf(BusinessException.class)
                .satisfies(err -> {
                    BusinessException ex = (BusinessException) err;
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("INTENT_NOT_SUPPORTED_IN_SLICE");
                });
    }

    @Test
    void codeOnlyPolicySlotAndSliceSupportMatchAdoptedE3() {
        assertThat(LifecycleIntentMapper.defaultPolicySlot("AMEND")).contains("AMENDMENT");
        assertThat(LifecycleIntentMapper.defaultPolicySlot("RENEW")).contains("RENEWAL");
        assertThat(LifecycleIntentMapper.isSupportedInSlice("AMEND")).isTrue();
        assertThat(LifecycleIntentMapper.isSupportedInSlice("RENEW")).isTrue();

        for (String unsupported : List.of("CANCEL", "SUSPEND", "RESUME", "TRANSFER", "CONVERT", "TRUE_UP", "RESTRUCTURE")) {
            assertThat(LifecycleIntentMapper.defaultPolicySlot(unsupported)).isEmpty();
            assertThat(LifecycleIntentMapper.isSupportedInSlice(unsupported)).isFalse();
        }
    }

    @Test
    void serviceAcceptsAmendAndRenewThroughCreatePriceAndSubmitWithMappedPolicySlot() {
        LifecycleCallers.signIn("seller", TENANT, "CPQ.User");
        LifecycleChangeService service = service();
        when(pricing.evaluateContinuation(any())).thenAnswer(invocation -> priced(invocation.getArgument(0)));

        // AMEND
        UUID amendId = service.create(request("AMEND"), null).body().getId();
        assertThat(stored.get(amendId).getIntent()).isEqualTo("AMEND");
        assertThat(stored.get(amendId).getLines()).allSatisfy(line ->
                assertThat(line.getPolicySlot()).isEqualTo("AMENDMENT"));
        service.price(amendId, priceCommand(0L));
        assertThat(service.submit(amendId, version(1L)).body().getStatus()).isEqualTo("IN_APPROVAL");

        // RENEW (also normalized from lowercase/trimmed input)
        UUID renewId = service.create(request("  renew "), null).body().getId();
        assertThat(stored.get(renewId).getIntent()).isEqualTo("RENEW");
        assertThat(stored.get(renewId).getLines()).allSatisfy(line ->
                assertThat(line.getPolicySlot()).isEqualTo("RENEWAL"));
        service.price(renewId, priceCommand(0L));
        LifecycleChangeResponse submittedRenew = service.submit(renewId, version(1L)).body();
        assertThat(submittedRenew.getIntent()).isEqualTo("RENEW");
        assertThat(submittedRenew.getStatus()).isEqualTo("IN_APPROVAL");
    }

    @ParameterizedTest
    @ValueSource(strings = {"CANCEL", "SUSPEND", "RESUME", "TRANSFER", "CONVERT", "TRUE_UP", "RESTRUCTURE", "EXTEND", "EXPAND", "UNKNOWN"})
    void createFailsClosedOnUnsupportedAndLegacyIntents(String intent) {
        LifecycleCallers.signIn("seller", TENANT, "CPQ.User");
        assertThatThrownBy(() -> service().create(request(intent), null))
                .isInstanceOf(BusinessException.class)
                .satisfies(err -> {
                    BusinessException ex = (BusinessException) err;
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("INTENT_NOT_SUPPORTED_IN_SLICE");
                });
        assertThat(stored).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"CANCEL", "SUSPEND", "RESUME", "TRANSFER", "CONVERT", "TRUE_UP", "RESTRUCTURE"})
    void submitFailsClosedWhenStoredRowCarriesUnsupportedCanonicalIntent(String intent) {
        LifecycleCallers.signIn("seller", TENANT, "CPQ.User");
        LifecycleChangeService service = service();
        when(pricing.evaluateContinuation(any())).thenAnswer(invocation -> priced(invocation.getArgument(0)));

        UUID id = service.create(request("AMEND"), null).body().getId();
        service.price(id, priceCommand(0L));
        // Simulate a storable DB row with one of the 7 non-slice canonical intents
        stored.get(id).setIntent(intent);

        assertThatThrownBy(() -> service.submit(id, version(1L)))
                .isInstanceOf(BusinessException.class)
                .satisfies(err -> {
                    BusinessException ex = (BusinessException) err;
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("INTENT_NOT_SUPPORTED_IN_SLICE");
                });
        assertThat(stored.get(id).getStatus()).isEqualTo(LifecycleChangeStatus.PRICED);
    }

    private LifecycleChangeService service() {
        LifecycleChangeService service =
                new LifecycleChangeService(changes, audit, subscriptions, pricing, json, createLock);
        service.setApprovalRouting(change -> { });
        return service;
    }

    private static CreateLifecycleChangeRequest request(String intent) {
        ChangeLineWrite line = new ChangeLineWrite();
        line.setActionCode("UPDATE");
        line.setQuantitySemantics("DELTA");
        line.setTargetSubscriptionId(SUBSCRIPTION);
        line.setObservedCommercialRevision(4L);
        line.setStartQty("10.0000");
        line.setDeltaQty("5.0000");
        line.setEndQty("15.0000");
        line.setEffectiveFrom(FROM);
        line.setEffectiveTo(TO);
        line.setProductExternalId("sku-seat");

        CreateLifecycleChangeRequest req = new CreateLifecycleChangeRequest();
        req.setIntent(intent);
        req.setInitiationTrigger("MANUAL");
        req.setActionDate(FROM);
        req.setContractEffectiveDate(FROM);
        req.setContractId(UUID.randomUUID());
        req.setCurrencyCode("USD");
        req.setLines(List.of(line));
        return req;
    }

    private static PriceLifecycleChangeRequest priceCommand(long version) {
        PriceLifecycleChangeRequest req = new PriceLifecycleChangeRequest();
        req.setVersion(version);
        return req;
    }

    private static VersionedCommand version(long version) {
        VersionedCommand cmd = new VersionedCommand();
        cmd.setVersion(version);
        return cmd;
    }

    @SuppressWarnings("unchecked")
    private static ApiResponse<ContinuationEvaluationView> priced(Map<String, Object> body) {
        List<Map<String, Object>> requested = (List<Map<String, Object>>) body.get("lines");
        List<ContinuationEvaluationView.Line> out = new ArrayList<>();
        int index = 1;
        for (Map<String, Object> item : requested) {
            ContinuationEvaluationView.Line line = new ContinuationEvaluationView.Line();
            line.setLineRef(String.valueOf(item.get("lineRef")));
            line.setProcedureStatus("PRICED");
            line.setPolicyDecisionId("dec-" + index++);
            line.setPolicyId("policy-lifecycle");
            line.setPolicyVersion("1");
            line.setTraceId("trace-548");
            line.setProductExternalId(String.valueOf(item.get("productExternalId")));
            line.setPricebookVersion("pb-2026.12");
            line.setEndQuantity(String.valueOf(item.get("endQuantity")));
            line.setUnitRate("50.0000");
            line.setAmount("750.0000");
            out.add(line);
        }
        ContinuationEvaluationView view = new ContinuationEvaluationView();
        view.setPolicyId("policy-lifecycle");
        view.setPolicyVersion("1");
        view.setTraceId("trace-548");
        view.setLines(out);
        ApiResponse<ContinuationEvaluationView> response = ApiResponse.success(view);
        response.setTraceId("trace-548");
        return response;
    }
}
