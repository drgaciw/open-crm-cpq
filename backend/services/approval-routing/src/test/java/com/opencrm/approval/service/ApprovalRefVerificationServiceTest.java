package com.opencrm.approval.service;

import com.opencrm.approval.domain.ApprovalRequest;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.domain.ApprovalType;
import com.opencrm.approval.dto.ApprovalRefVerificationDto;
import com.opencrm.approval.dto.ApprovalRefVerificationStatus;
import com.opencrm.approval.repository.ApprovalRequestRepository;
import com.opencrm.security.test.TestCallers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-1007 ApprovalRefVerificationService unit tests")
class ApprovalRefVerificationServiceTest {

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";

    private ApprovalRequestRepository repository;
    private ApprovalRefVerificationService service;

    @BeforeEach
    void setUp() {
        repository = mock(ApprovalRequestRepository.class);
        service = new ApprovalRefVerificationService(repository);
    }

    @AfterEach
    void clearSecurity() {
        TestCallers.clear();
    }

    @Test
    @DisplayName("VALID_APPROVED: matches exact uuid first, then APR-<id> and plain numeric <id>")
    void validApprovedByUuidAprPrefixAndNumericId() {
        ApprovalRequest byUuid = request(42L, "uuid-42", TENANT_A, ApprovalStatus.APPROVED, null);
        when(repository.findByUuidAndDeletedFalse("uuid-42")).thenReturn(Optional.of(byUuid));

        ApprovalRefVerificationDto uuidResult = service.verify("uuid-42", TENANT_A);
        assertThat(uuidResult.valid()).isTrue();
        assertThat(uuidResult.status()).isEqualTo(ApprovalRefVerificationStatus.VALID_APPROVED);
        assertThat(uuidResult.approvalId()).isEqualTo(42L);
        assertThat(uuidResult.approvalStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(uuidResult.tenantId()).isEqualTo(TENANT_A);

        when(repository.findByUuidAndDeletedFalse("APR-42")).thenReturn(Optional.empty());
        when(repository.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(byUuid));

        ApprovalRefVerificationDto aprResult = service.verify("APR-42", TENANT_A);
        assertThat(aprResult.valid()).isTrue();
        assertThat(aprResult.status()).isEqualTo(ApprovalRefVerificationStatus.VALID_APPROVED);
        assertThat(aprResult.approvalId()).isEqualTo(42L);

        when(repository.findByUuidAndDeletedFalse("42")).thenReturn(Optional.empty());
        ApprovalRefVerificationDto numericResult = service.verify("42", TENANT_A);
        assertThat(numericResult.valid()).isTrue();
        assertThat(numericResult.status()).isEqualTo(ApprovalRefVerificationStatus.VALID_APPROVED);
        verify(repository).findByUuidAndDeletedFalse("42");
    }

    @Test
    @DisplayName("NOT_FOUND: returns valid=false and null fields for missing, blank, or non-numeric ref")
    void notFoundForMissingBlankOrUnparseable() {
        assertThat(service.verify(null, TENANT_A)).isEqualTo(ApprovalRefVerificationDto.notFound());
        assertThat(service.verify("   ", TENANT_A)).isEqualTo(ApprovalRefVerificationDto.notFound());

        when(repository.findByUuidAndDeletedFalse("APR-999")).thenReturn(Optional.empty());
        when(repository.findByIdAndDeletedFalse(999L)).thenReturn(Optional.empty());
        ApprovalRefVerificationDto missing = service.verify("APR-999", TENANT_A);
        assertThat(missing.valid()).isFalse();
        assertThat(missing.status()).isEqualTo(ApprovalRefVerificationStatus.NOT_FOUND);
        assertThat(missing.approvalId()).isNull();
        assertThat(missing.approvalStatus()).isNull();
        assertThat(missing.tenantId()).isNull();
    }

    @Test
    @DisplayName("TENANT_MISMATCH: fails closed without leaking approvalId, approvalStatus, or tenantId")
    void tenantMismatchDoesNotLeakCrossTenantMetadata() {
        ApprovalRequest tenantBApproval = request(77L, "uuid-77", TENANT_B, ApprovalStatus.APPROVED, null);
        when(repository.findByUuidAndDeletedFalse("uuid-77")).thenReturn(Optional.of(tenantBApproval));

        ApprovalRefVerificationDto mismatch = service.verify("uuid-77", TENANT_A);
        assertThat(mismatch.valid()).isFalse();
        assertThat(mismatch.status()).isEqualTo(ApprovalRefVerificationStatus.TENANT_MISMATCH);
        assertThat(mismatch.approvalId()).isNull();
        assertThat(mismatch.approvalStatus()).isNull();
        assertThat(mismatch.tenantId()).isNull();

        ApprovalRequest nullTenantApproval = request(78L, "uuid-78", null, ApprovalStatus.APPROVED, null);
        when(repository.findByUuidAndDeletedFalse("uuid-78")).thenReturn(Optional.of(nullTenantApproval));
        assertThat(service.verify("uuid-78", TENANT_A)).isEqualTo(ApprovalRefVerificationDto.tenantMismatch());

        // Blank requested tenantId also fails closed with TENANT_MISMATCH
        assertThat(service.verify("uuid-77", "  ")).isEqualTo(ApprovalRefVerificationDto.tenantMismatch());

        // Verified JWT tid mismatch fails closed even if query param matches entity tenant
        TestCallers.signInUserInTenant("caller", TENANT_A, null, "Internal.Invoke");
        assertThat(service.verify("uuid-77", TENANT_B)).isEqualTo(ApprovalRefVerificationDto.tenantMismatch());
    }

    @Test
    @DisplayName("NOT_APPROVED: returns valid=false for PENDING, REJECTED, and CANCELLED same-tenant approvals")
    void notApprovedForPendingRejectedOrCancelled() {
        for (ApprovalStatus status : new ApprovalStatus[]{ApprovalStatus.PENDING, ApprovalStatus.REJECTED, ApprovalStatus.CANCELLED}) {
            ApprovalRequest row = request(55L, "uuid-" + status, TENANT_A, status, null);
            when(repository.findByUuidAndDeletedFalse("uuid-" + status)).thenReturn(Optional.of(row));

            ApprovalRefVerificationDto result = service.verify("uuid-" + status, TENANT_A);
            assertThat(result.valid()).isFalse();
            assertThat(result.status()).isEqualTo(ApprovalRefVerificationStatus.NOT_APPROVED);
            assertThat(result.approvalId()).isEqualTo(55L);
            assertThat(result.approvalStatus()).isEqualTo(status);
            assertThat(result.tenantId()).isEqualTo(TENANT_A);
        }
    }

    @Test
    @DisplayName("SUPERSEDED: returns valid=false when status is SUPERSEDED or supersededBy is non-null")
    void supersededWhenStatusSupersededOrSupersededByPresent() {
        ApprovalRequest supersededStatus = request(81L, "uuid-sup-1", TENANT_A, ApprovalStatus.SUPERSEDED, 82L);
        when(repository.findByUuidAndDeletedFalse("uuid-sup-1")).thenReturn(Optional.of(supersededStatus));

        ApprovalRefVerificationDto r1 = service.verify("uuid-sup-1", TENANT_A);
        assertThat(r1.valid()).isFalse();
        assertThat(r1.status()).isEqualTo(ApprovalRefVerificationStatus.SUPERSEDED);
        assertThat(r1.approvalId()).isEqualTo(81L);
        assertThat(r1.approvalStatus()).isEqualTo(ApprovalStatus.SUPERSEDED);

        ApprovalRequest supersededPointer = request(83L, "uuid-sup-2", TENANT_A, ApprovalStatus.APPROVED, 84L);
        when(repository.findByUuidAndDeletedFalse("uuid-sup-2")).thenReturn(Optional.of(supersededPointer));

        ApprovalRefVerificationDto r2 = service.verify("uuid-sup-2", TENANT_A);
        assertThat(r2.valid()).isFalse();
        assertThat(r2.status()).isEqualTo(ApprovalRefVerificationStatus.SUPERSEDED);
        assertThat(r2.approvalId()).isEqualTo(83L);
    }

    @Test
    @DisplayName("scoped VALID_APPROVED: CONTRACT_MODIFICATION row on one of the expected quote identifiers is accepted")
    void scopedValidApprovedWhenTypeAndQuoteMatch() {
        ApprovalRequest row = request(42L, "uuid-42", TENANT_A, ApprovalStatus.APPROVED, null);
        when(repository.findByUuidAndDeletedFalse("uuid-42")).thenReturn(Optional.of(row));

        ApprovalRefVerificationDto result = service.verify(
                "uuid-42", TENANT_A, "CONTRACT_MODIFICATION", List.of("0f0e-uuid-of-quote", "q-1"));

        assertThat(result.valid()).isTrue();
        assertThat(result.status()).isEqualTo(ApprovalRefVerificationStatus.VALID_APPROVED);
        assertThat(result.approvalId()).isEqualTo(42L);
    }

    @Test
    @DisplayName("WRONG_TYPE: an APPROVED row of another approval type (or an unknown expected type) is refused")
    void wrongTypeRefused() {
        ApprovalRequest discount = request(43L, "uuid-43", TENANT_A, ApprovalStatus.APPROVED, null);
        discount.setApprovalType(ApprovalType.DISCOUNT);
        when(repository.findByUuidAndDeletedFalse("uuid-43")).thenReturn(Optional.of(discount));

        ApprovalRefVerificationDto result = service.verify("uuid-43", TENANT_A, "CONTRACT_MODIFICATION", List.of("Q-1"));
        assertThat(result.valid()).isFalse();
        assertThat(result.status()).isEqualTo(ApprovalRefVerificationStatus.WRONG_TYPE);
        assertThat(result.approvalId()).isEqualTo(43L);
        assertThat(result.tenantId()).isEqualTo(TENANT_A);

        ApprovalRequest cm = request(44L, "uuid-44", TENANT_A, ApprovalStatus.APPROVED, null);
        when(repository.findByUuidAndDeletedFalse("uuid-44")).thenReturn(Optional.of(cm));
        assertThat(service.verify("uuid-44", TENANT_A, "NOT_A_TYPE", null).status())
                .isEqualTo(ApprovalRefVerificationStatus.WRONG_TYPE);
    }

    @Test
    @DisplayName("QUOTE_MISMATCH: an APPROVED row bound to another quote, or blank-only quote ids, is refused")
    void quoteMismatchRefused() {
        ApprovalRequest row = request(45L, "uuid-45", TENANT_A, ApprovalStatus.APPROVED, null);
        when(repository.findByUuidAndDeletedFalse("uuid-45")).thenReturn(Optional.of(row));

        ApprovalRefVerificationDto result = service.verify("uuid-45", TENANT_A, "CONTRACT_MODIFICATION", List.of("Q-2", "77"));
        assertThat(result.valid()).isFalse();
        assertThat(result.status()).isEqualTo(ApprovalRefVerificationStatus.QUOTE_MISMATCH);
        assertThat(result.approvalId()).isEqualTo(45L);

        assertThat(service.verify("uuid-45", TENANT_A, null, java.util.Arrays.asList(" ", null)).status())
                .isEqualTo(ApprovalRefVerificationStatus.QUOTE_MISMATCH);
    }

    @Test
    @DisplayName("scope checks never leak another tenant's row: cross-tenant ref stays TENANT_MISMATCH with null fields")
    void scopedCrossTenantStaysTenantMismatch() {
        ApprovalRequest other = request(46L, "uuid-46", TENANT_B, ApprovalStatus.APPROVED, null);
        other.setApprovalType(ApprovalType.DISCOUNT);
        when(repository.findByUuidAndDeletedFalse("uuid-46")).thenReturn(Optional.of(other));

        assertThat(service.verify("uuid-46", TENANT_A, "CONTRACT_MODIFICATION", List.of("Q-9")))
                .isEqualTo(ApprovalRefVerificationDto.tenantMismatch());
    }

    @Test
    @DisplayName("scoped refusal order: PENDING/REJECTED/SUPERSEDED rows of the right type and quote keep their status codes")
    void scopedStatusRefusals() {
        ApprovalRequest pending = request(47L, "uuid-47", TENANT_A, ApprovalStatus.PENDING, null);
        ApprovalRequest rejected = request(48L, "uuid-48", TENANT_A, ApprovalStatus.REJECTED, null);
        ApprovalRequest superseded = request(49L, "uuid-49", TENANT_A, ApprovalStatus.SUPERSEDED, 50L);
        when(repository.findByUuidAndDeletedFalse("uuid-47")).thenReturn(Optional.of(pending));
        when(repository.findByUuidAndDeletedFalse("uuid-48")).thenReturn(Optional.of(rejected));
        when(repository.findByUuidAndDeletedFalse("uuid-49")).thenReturn(Optional.of(superseded));

        assertThat(service.verify("uuid-47", TENANT_A, "CONTRACT_MODIFICATION", List.of("Q-1")).status())
                .isEqualTo(ApprovalRefVerificationStatus.NOT_APPROVED);
        assertThat(service.verify("uuid-48", TENANT_A, "CONTRACT_MODIFICATION", List.of("Q-1")).status())
                .isEqualTo(ApprovalRefVerificationStatus.NOT_APPROVED);
        assertThat(service.verify("uuid-49", TENANT_A, "CONTRACT_MODIFICATION", List.of("Q-1")).status())
                .isEqualTo(ApprovalRefVerificationStatus.SUPERSEDED);
    }

    private static ApprovalRequest request(Long id, String uuid, String tenantId, ApprovalStatus status, Long supersededBy) {
        ApprovalRequest req = ApprovalRequest.builder()
                .quoteId("Q-1")
                .tenantId(tenantId)
                .approvalType(ApprovalType.CONTRACT_MODIFICATION)
                .status(status)
                .requesterId("seller-1")
                .supersededBy(supersededBy)
                .build();
        req.setId(id);
        req.setUuid(uuid);
        return req;
    }
}
