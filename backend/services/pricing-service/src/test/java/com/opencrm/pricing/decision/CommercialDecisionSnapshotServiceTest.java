package com.opencrm.pricing.decision;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.pricing.decision.CommercialDecisionDtos.CommercialDecisionSnapshotDto;
import com.opencrm.pricing.decision.CommercialDecisionDtos.ConfirmCommercialDecisionRequest;
import com.opencrm.pricing.decision.CommercialDecisionDtos.DigestVerificationDto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for DRG-612 {@link CommercialDecisionSnapshotService}.
 */
@Tag("unit")
@ExtendWith(MockitoExtension.class)
class CommercialDecisionSnapshotServiceTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final Instant FIXED_NOW = Instant.parse("2026-12-08T15:00:00.123456Z");

    @Mock
    private CommercialDecisionSnapshotRepository repository;

    private CommercialDecisionSnapshotService service;

    @BeforeEach
    void setUp() {
        service = new CommercialDecisionSnapshotService(repository, Clock.fixed(FIXED_NOW, ZoneOffset.UTC));
    }

    @Test
    @DisplayName("confirm persists canonical SHA-256 digest, replays identically on reordered JSON, and returns 409 on digest mismatch")
    void confirmIdempotentReplayAndConflict() {
        Map<String, Object> inputsA = new LinkedHashMap<>();
        inputsA.put("b", 2);
        inputsA.put("a", 1);

        Map<String, Object> inputsB = new LinkedHashMap<>();
        inputsB.put("a", 1);
        inputsB.put("b", 2);

        ConfirmCommercialDecisionRequest reqA = baseRequest("idem-1", inputsA, new BigDecimal("100.00"), false);
        when(repository.findByTenantIdAndIdempotencyKey(TENANT_A, "idem-1")).thenReturn(Optional.empty());
        when(repository.saveAndFlush(any(CommercialDecisionSnapshot.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        CommercialDecisionSnapshotDto created = service.confirm(TENANT_A, "oid-rep-1", reqA);
        assertThat(created.idempotentReplay()).isFalse();
        assertThat(created.snapshotDigest()).matches("^[0-9a-f]{64}$");
        assertThat(created.inputsJson()).isEqualTo("{\"a\":1,\"b\":2}");
        assertThat(created.confirmedAt()).isEqualTo(FIXED_NOW);
        assertThat(created.retentionUntil()).isAfter(created.confirmedAt());

        CommercialDecisionSnapshot persisted = CommercialDecisionSnapshot.builder()
                .id(created.id())
                .tenantId(created.tenantId())
                .idempotencyKey(created.idempotencyKey())
                .quoteId(created.quoteId())
                .quoteLineId(created.quoteLineId())
                .policyId(created.policyId())
                .policyVersion(created.policyVersion())
                .pricingMode(created.pricingMode())
                .scheduleRevision(created.scheduleRevision())
                .currencyCode(created.currencyCode())
                .confirmedUnitPrice(created.confirmedUnitPrice())
                .confirmedExtendedAmount(created.confirmedExtendedAmount())
                .inputsJson(created.inputsJson())
                .outputsJson(created.outputsJson())
                .explanationsJson(created.explanationsJson())
                .snapshotDigest(created.snapshotDigest())
                .actorId(created.actorId())
                .confirmedAt(created.confirmedAt())
                .retentionUntil(created.retentionUntil())
                .build();

        // Replay with differently ordered JSON keys -> same canonical digest -> idempotentReplay = true
        when(repository.findByTenantIdAndIdempotencyKey(TENANT_A, "idem-1")).thenReturn(Optional.of(persisted));
        ConfirmCommercialDecisionRequest reqReplay = baseRequest("idem-1", inputsB, new BigDecimal("100.0000"), false);
        CommercialDecisionSnapshotDto replayed = service.confirm(TENANT_A, "oid-rep-1", reqReplay);
        assertThat(replayed.idempotentReplay()).isTrue();
        assertThat(replayed.id()).isEqualTo(created.id());
        assertThat(replayed.snapshotDigest()).isEqualTo(created.snapshotDigest());

        // Same idempotencyKey with altered price -> 409 IDEMPOTENCY_CONFLICT
        ConfirmCommercialDecisionRequest reqConflict = baseRequest("idem-1", inputsB, new BigDecimal("105.0000"), false);
        assertThatThrownBy(() -> service.confirm(TENANT_A, "oid-rep-1", reqConflict))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo(CommercialDecisionSnapshotService.IDEMPOTENCY_CONFLICT);
                });
    }

    @Test
    @DisplayName("rejects previewOnly=true (422 PREVIEW_CANNOT_CONFIRM), missing tenant, and blank/generic actor (403)")
    void rejectsPreviewMissingTenantAndInvalidActor() {
        ConfirmCommercialDecisionRequest previewReq =
                baseRequest("idem-prev", Map.of("qty", 5), new BigDecimal("50.00"), true);

        assertThatThrownBy(() -> service.confirm(TENANT_A, "oid-rep-1", previewReq))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(CommercialDecisionSnapshotService.PREVIEW_CANNOT_CONFIRM);
                });
        verify(repository, never()).saveAndFlush(any());

        ConfirmCommercialDecisionRequest validReq =
                baseRequest("idem-ok", Map.of("qty", 5), new BigDecimal("50.00"), false);
        assertThatThrownBy(() -> service.confirm(" ", "oid-rep-1", validReq))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo(CommercialDecisionSnapshotService.TENANT_REQUIRED);
                });

        assertThatThrownBy(() -> service.confirm(TENANT_A, "system", validReq))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo(CommercialDecisionSnapshotService.ACTOR_REQUIRED);
                });
    }

    @Test
    @DisplayName("verifyDigest recomputes canonical SHA-256 and cross-tenant getById throws 404")
    void verifyDigestAndCrossTenantNotFound() {
        UUID id = UUID.randomUUID();
        String canonicalInputs = "{\"qty\":10}";
        String canonicalOutputs = "{\"net\":1000}";
        String canonicalExplanations = "[\"RENEWAL_EXIT_RATE\"]";
        String digest = service.computeSnapshotDigest(
                TENANT_A, "Q-1", "QL-1", "POL-1", "v1", "RENEWAL_EXIT_RATE", 2L, "USD",
                new BigDecimal("100.0000"), new BigDecimal("1000.0000"),
                canonicalInputs, canonicalOutputs, canonicalExplanations);

        // Simulate Postgres JSONB whitespace reformatting on read
        CommercialDecisionSnapshot stored = CommercialDecisionSnapshot.builder()
                .id(id)
                .tenantId(TENANT_A)
                .idempotencyKey("idem-verify")
                .quoteId("Q-1")
                .quoteLineId("QL-1")
                .policyId("POL-1")
                .policyVersion("v1")
                .pricingMode("RENEWAL_EXIT_RATE")
                .scheduleRevision(2L)
                .currencyCode("USD")
                .confirmedUnitPrice(new BigDecimal("100.0000"))
                .confirmedExtendedAmount(new BigDecimal("1000.0000"))
                .inputsJson("{ \"qty\" : 10 }")
                .outputsJson("{ \"net\" : 1000 }")
                .explanationsJson("[ \"RENEWAL_EXIT_RATE\" ]")
                .snapshotDigest(digest)
                .actorId("oid-rep-1")
                .confirmedAt(FIXED_NOW)
                .retentionUntil(FIXED_NOW.plusSeconds(86400))
                .build();

        when(repository.findByIdAndTenantId(id, TENANT_A)).thenReturn(Optional.of(stored));
        DigestVerificationDto verification = service.verifyDigest(TENANT_A, id);
        assertThat(verification.digestValid()).isTrue();
        assertThat(verification.recomputedDigest()).isEqualTo(digest);

        when(repository.findByIdAndTenantId(id, "other-tenant")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getById("other-tenant", id))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    private static ConfirmCommercialDecisionRequest baseRequest(
            String idemKey, Object inputs, BigDecimal unitPrice, boolean previewOnly) {
        return new ConfirmCommercialDecisionRequest(
                idemKey,
                "Q-100",
                "QL-1",
                "RENEWAL_POLICY",
                "2026.1",
                "RENEWAL_EXIT_RATE",
                3L,
                "USD",
                unitPrice,
                unitPrice.multiply(BigDecimal.TEN),
                inputs,
                Map.of("extended", unitPrice.multiply(BigDecimal.TEN)),
                List.of("EXIT_RATE_CARRY_FORWARD"),
                previewOnly,
                365
        );
    }
}
