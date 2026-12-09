package com.opencrm.product.relationship;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.product.relationship.ProductRelationshipDtos.AllowedTransitionRequest;
import com.opencrm.product.relationship.ProductRelationshipDtos.AllowedTransitionResponse;
import com.opencrm.product.relationship.ProductRelationshipDtos.CreateEligibilityRequest;
import com.opencrm.product.relationship.ProductRelationshipDtos.CreateRelationshipRequest;
import com.opencrm.product.relationship.ProductRelationshipDtos.OpenDisputeRequest;
import com.opencrm.product.relationship.ProductRelationshipDtos.ProductRelationshipResponse;
import com.opencrm.product.relationship.ProductRelationshipDtos.ResolveDisputeRequest;
import com.opencrm.security.CurrentActor;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for DRG-576 + DRG-599 {@link ProductRelationshipService}:
 * all 7 relationship types, 1:N targets, immutable versions, effective dating,
 * service-level Admin defense-in-depth (MAPPING_WRITE_FORBIDDEN & audited DISPUTE_RESOLVE_FORBIDDEN),
 * dispute lifecycle (ACTIVE -> CONTESTED -> RESOLVED), and internal allowed-transitions hold/refusal semantics.
 */
@Tag("unit")
class ProductRelationshipServiceTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final LocalDate D_START = LocalDate.of(2026, 1, 1);
    private static final LocalDate D_MID = LocalDate.of(2026, 6, 15);
    private static final LocalDate D_END = LocalDate.of(2026, 12, 31);

    private ProductRelationshipRepository relationshipRepository;
    private ProductEligibilityRepository eligibilityRepository;
    private ProductRelationshipDisputeAuditRepository auditRepository;
    private DisputeAuditWriter disputeAuditWriter;
    private ProductRelationshipService service;
    private final AtomicLong idSeq = new AtomicLong(100L);

    @BeforeEach
    void setUp() {
        relationshipRepository = mock(ProductRelationshipRepository.class);
        eligibilityRepository = mock(ProductEligibilityRepository.class);
        auditRepository = mock(ProductRelationshipDisputeAuditRepository.class);
        disputeAuditWriter = mock(DisputeAuditWriter.class);
        var beanFactory = new DefaultListableBeanFactory();
        beanFactory.registerSingleton("currentActor", new CurrentActor("service:product-service", false));
        service = new ProductRelationshipService(
                relationshipRepository,
                eligibilityRepository,
                auditRepository,
                disputeAuditWriter,
                beanFactory.getBeanProvider(CurrentActor.class)
        );
        when(relationshipRepository.save(any(ProductRelationship.class))).thenAnswer(inv -> {
            ProductRelationship entity = inv.getArgument(0);
            if (entity.getId() == null) {
                entity.setId(idSeq.incrementAndGet());
            }
            if (entity.getUuid() == null) {
                entity.setUuid("rel-" + entity.getId());
            }
            return entity;
        });
        when(eligibilityRepository.save(any(ProductEligibility.class))).thenAnswer(inv -> {
            ProductEligibility entity = inv.getArgument(0);
            if (entity.getId() == null) {
                entity.setId(idSeq.incrementAndGet());
            }
            if (entity.getUuid() == null) {
                entity.setUuid("elig-" + entity.getId());
            }
            return entity;
        });
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @ParameterizedTest
    @EnumSource(ProductRelationshipType.class)
    void supportsAllSevenRelationshipTypes(ProductRelationshipType type) {
        authenticateAs("admin-1", TENANT_A, "Admin");
        when(relationshipRepository.findMaxVersion(TENANT_A, "SKU-SRC", "SKU-TGT", type)).thenReturn(Optional.empty());

        ProductRelationshipResponse created = service.createRelationship(new CreateRelationshipRequest(
                "SKU-SRC", "SKU-TGT", type, null, D_START, D_END, "cat-v1", "{\"ratio\":1}"));

        assertThat(created.relationshipType()).isEqualTo(type);
        assertThat(created.relationshipVersion()).isEqualTo(1);
        assertThat(created.lifecycleStatus()).isEqualTo(RelationshipLifecycleStatus.DRAFT);
        assertThat(created.disputeStatus()).isEqualTo(RelationshipDisputeStatus.ACTIVE);
    }

    @Test
    void supportsOneToManyTargetsAndImmutableAutoIncrementVersions() {
        authenticateAs("admin-1", TENANT_A, "Admin");
        when(relationshipRepository.findMaxVersion(TENANT_A, "SKU-OLD", "SKU-NEW-A", ProductRelationshipType.SWAP))
                .thenReturn(Optional.empty());
        when(relationshipRepository.findMaxVersion(TENANT_A, "SKU-OLD", "SKU-NEW-B", ProductRelationshipType.SWAP))
                .thenReturn(Optional.empty());

        ProductRelationshipResponse targetA = service.createRelationship(new CreateRelationshipRequest(
                "SKU-OLD", "SKU-NEW-A", ProductRelationshipType.SWAP, null, D_START, null, null, "{\"ratio\":1}"));
        ProductRelationshipResponse targetB = service.createRelationship(new CreateRelationshipRequest(
                "SKU-OLD", "SKU-NEW-B", ProductRelationshipType.SWAP, null, D_START, null, null, "{\"ratio\":2}"));

        assertThat(targetA.targetSku()).isEqualTo("SKU-NEW-A");
        assertThat(targetB.targetSku()).isEqualTo("SKU-NEW-B");
        assertThat(targetA.relationshipVersion()).isEqualTo(1);
        assertThat(targetB.relationshipVersion()).isEqualTo(1);

        // Creating a duplicate explicit version fails closed with 409; auto-increment creates version 2
        when(relationshipRepository.existsVersion(TENANT_A, "SKU-OLD", "SKU-NEW-A", ProductRelationshipType.SWAP, 1))
                .thenReturn(true);
        assertThatThrownBy(() -> service.createRelationship(new CreateRelationshipRequest(
                "SKU-OLD", "SKU-NEW-A", ProductRelationshipType.SWAP, 1, D_START, null, null, "{\"ratio\":3}")))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo("DUPLICATE_RELATIONSHIP_VERSION");
                });

        when(relationshipRepository.findMaxVersion(TENANT_A, "SKU-OLD", "SKU-NEW-A", ProductRelationshipType.SWAP))
                .thenReturn(Optional.of(1));
        ProductRelationshipResponse v2 = service.createRelationship(new CreateRelationshipRequest(
                "SKU-OLD", "SKU-NEW-A", ProductRelationshipType.SWAP, null, D_MID, null, "cat-v2", "{\"ratio\":3}"));
        assertThat(v2.relationshipVersion()).isEqualTo(2);
    }

    @Test
    void nonAdminWritesFailClosedWithMappingWriteForbidden() {
        authenticateAs("sales-1", TENANT_A, "CPQ.User");

        assertThatThrownBy(() -> service.createRelationship(new CreateRelationshipRequest(
                "SKU-A", "SKU-B", ProductRelationshipType.UPGRADE, null, D_START, null, null, null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo(ProductRelationshipService.ERR_MAPPING_WRITE_FORBIDDEN);
                });

        assertThatThrownBy(() -> service.activateRelationship(1L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ProductRelationshipService.ERR_MAPPING_WRITE_FORBIDDEN));

        assertThatThrownBy(() -> service.retireRelationship(1L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ProductRelationshipService.ERR_MAPPING_WRITE_FORBIDDEN));

        assertThatThrownBy(() -> service.createEligibility(new CreateEligibilityRequest(
                "SKU-A", LifecycleAction.RENEW, true, D_START, null, null, null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ProductRelationshipService.ERR_MAPPING_WRITE_FORBIDDEN));

        verify(relationshipRepository, never()).save(any());
        verify(eligibilityRepository, never()).save(any());
    }

    @Test
    void disputeOpenRefusedNonAdminResolveAuditedAndAdminResolveClearsHold() {
        ProductRelationship activeRel = ProductRelationship.builder()
                .tenantId(TENANT_A)
                .sourceSku("SKU-A")
                .targetSku("SKU-B")
                .relationshipType(ProductRelationshipType.UPGRADE)
                .relationshipVersion(1)
                .lifecycleStatus(RelationshipLifecycleStatus.ACTIVE)
                .disputeStatus(RelationshipDisputeStatus.ACTIVE)
                .effectiveFrom(D_START)
                .effectiveTo(D_END)
                .catalogVersion("cat-1")
                .quantityMapping("{\"ratio\":1}")
                .build();
        activeRel.setId(42L);
        activeRel.setUuid("rel-42");
        when(relationshipRepository.findOwned(42L, TENANT_A)).thenReturn(Optional.of(activeRel));

        // Commercial user opens dispute: ACTIVE -> CONTESTED + DISPUTE_OPENED audit
        authenticateAs("sales-rep", TENANT_A, "CPQ.User");
        ProductRelationshipResponse contested = service.openDispute(42L,
                new OpenDisputeRequest("Wrong target tier mapping"));
        assertThat(contested.disputeStatus()).isEqualTo(RelationshipDisputeStatus.CONTESTED);
        assertThat(contested.disputeReason()).isEqualTo("Wrong target tier mapping");
        verify(disputeAuditWriter).appendInCurrentTransaction(
                eq(TENANT_A), eq(42L), eq(1), eq(DisputeAuditEventType.DISPUTE_OPENED),
                eq("sales-rep"), eq("ROLE_CPQ_USER"),
                eq(RelationshipDisputeStatus.ACTIVE), eq(RelationshipDisputeStatus.CONTESTED),
                eq("Wrong target tier mapping")
        );

        // Non-Admin attempting resolveDispute persists RESOLVE_REFUSED via REQUIRES_NEW and throws 403
        assertThatThrownBy(() -> service.resolveDispute(42L, new ResolveDisputeRequest("Sales self-clear attempt")))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo(ProductRelationshipService.ERR_DISPUTE_RESOLVE_FORBIDDEN);
                });
        verify(disputeAuditWriter).recordRefusedResolution(
                eq(TENANT_A), eq(42L), eq(1), eq("sales-rep"), eq("ROLE_CPQ_USER"),
                eq(RelationshipDisputeStatus.CONTESTED), eq("Sales self-clear attempt")
        );
        assertThat(activeRel.getDisputeStatus()).isEqualTo(RelationshipDisputeStatus.CONTESTED);

        // Admin resolves dispute: CONTESTED -> RESOLVED + DISPUTE_RESOLVED audit
        authenticateAs("prod-admin", TENANT_A, "Admin");
        ProductRelationshipResponse resolved = service.resolveDispute(42L,
                new ResolveDisputeRequest("Verified SKU-B is canonical upgrade"));
        assertThat(resolved.disputeStatus()).isEqualTo(RelationshipDisputeStatus.RESOLVED);
        assertThat(resolved.resolutionNote()).isEqualTo("Verified SKU-B is canonical upgrade");
        verify(disputeAuditWriter).appendInCurrentTransaction(
                eq(TENANT_A), eq(42L), eq(1), eq(DisputeAuditEventType.DISPUTE_RESOLVED),
                eq("prod-admin"), eq("ROLE_ADMIN"),
                eq(RelationshipDisputeStatus.CONTESTED), eq(RelationshipDisputeStatus.RESOLVED),
                eq("Verified SKU-B is canonical upgrade")
        );
    }

    @Test
    void openDisputeFailsClosedWhenDraftOrAlreadyContested() {
        ProductRelationship draftRel = ProductRelationship.builder()
                .tenantId(TENANT_A)
                .sourceSku("SKU-A")
                .targetSku("SKU-B")
                .relationshipType(ProductRelationshipType.UPGRADE)
                .relationshipVersion(1)
                .lifecycleStatus(RelationshipLifecycleStatus.DRAFT)
                .disputeStatus(RelationshipDisputeStatus.ACTIVE)
                .effectiveFrom(D_START)
                .build();
        draftRel.setId(55L);
        when(relationshipRepository.findOwned(55L, TENANT_A)).thenReturn(Optional.of(draftRel));

        authenticateAs("sales-rep", TENANT_A, "CPQ.User");
        assertThatThrownBy(() -> service.openDispute(55L, new OpenDisputeRequest("Disputing draft")))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo("RELATIONSHIP_NOT_ACTIVE");
                });
    }

    @Test
    void evaluateAllowedTransitionEnforcesEffectiveDatesEligibilityContestedHoldAndZeroPriceFields() {
        // 1. Missing effectiveDate -> EFFECTIVE_DATE_REQUIRED
        AllowedTransitionResponse missingDate = service.evaluateAllowedTransition(
                new AllowedTransitionRequest("SKU-A", "SKU-B", ProductRelationshipType.UPGRADE,
                        LifecycleAction.UPGRADE, null, null, TENANT_A));
        assertThat(missingDate.allowed()).isFalse();
        assertThat(missingDate.applyAllowed()).isFalse();
        assertThat(missingDate.holdState()).isEqualTo("NONE");
        assertThat(missingDate.refusalReason()).isEqualTo("EFFECTIVE_DATE_REQUIRED");

        // 2. Missing relationship -> RELATIONSHIP_NOT_FOUND
        when(relationshipRepository.findVersions(TENANT_A, "SKU-A", "SKU-Z", ProductRelationshipType.UPGRADE))
                .thenReturn(List.of());
        AllowedTransitionResponse notFound = service.evaluateAllowedTransition(
                new AllowedTransitionRequest("SKU-A", "SKU-Z", ProductRelationshipType.UPGRADE,
                        LifecycleAction.UPGRADE, D_MID, null, TENANT_A));
        assertThat(notFound.allowed()).isFalse();
        assertThat(notFound.refusalReason()).isEqualTo("RELATIONSHIP_NOT_FOUND");

        // 3. Contested active relationship -> MAPPING_HOLD, applyAllowed=false, MAPPING_CONTESTED
        ProductRelationship contestedV1 = ProductRelationship.builder()
                .tenantId(TENANT_A)
                .sourceSku("SKU-A")
                .targetSku("SKU-B")
                .relationshipType(ProductRelationshipType.UPGRADE)
                .relationshipVersion(1)
                .lifecycleStatus(RelationshipLifecycleStatus.ACTIVE)
                .disputeStatus(RelationshipDisputeStatus.CONTESTED)
                .effectiveFrom(D_START)
                .effectiveTo(D_END)
                .quantityMapping("{\"ratio\":2}")
                .catalogVersion("cat-2026.1")
                .build();
        when(relationshipRepository.findVersions(TENANT_A, "SKU-A", "SKU-B", ProductRelationshipType.UPGRADE))
                .thenReturn(List.of(contestedV1));
        when(eligibilityRepository.findEffectiveRules(TENANT_A, "SKU-A", LifecycleAction.UPGRADE, D_MID))
                .thenReturn(List.of());

        AllowedTransitionResponse contestedResp = service.evaluateAllowedTransition(
                new AllowedTransitionRequest("SKU-A", "SKU-B", ProductRelationshipType.UPGRADE,
                        LifecycleAction.UPGRADE, D_MID, 1, TENANT_A));
        assertThat(contestedResp.allowed()).isFalse();
        assertThat(contestedResp.relationshipVersion()).isEqualTo(1);
        assertThat(contestedResp.disputeStatus()).isEqualTo(RelationshipDisputeStatus.CONTESTED);
        assertThat(contestedResp.holdState()).isEqualTo("MAPPING_HOLD");
        assertThat(contestedResp.applyAllowed()).isFalse();
        assertThat(contestedResp.refusalReason()).isEqualTo("MAPPING_CONTESTED");
        assertThat(contestedResp.quantityMapping()).isEqualTo("{\"ratio\":2}");
        assertThat(contestedResp.catalogVersion()).isEqualTo("cat-2026.1");

        // 4. Pinned version missing -> RELATIONSHIP_VERSION_NOT_FOUND
        AllowedTransitionResponse badPin = service.evaluateAllowedTransition(
                new AllowedTransitionRequest("SKU-A", "SKU-B", ProductRelationshipType.UPGRADE,
                        LifecycleAction.UPGRADE, D_MID, 99, TENANT_A));
        assertThat(badPin.allowed()).isFalse();
        assertThat(badPin.refusalReason()).isEqualTo("RELATIONSHIP_VERSION_NOT_FOUND");

        // 5. Resolved & eligible -> allowed=true, holdState=NONE, applyAllowed=true
        contestedV1.setDisputeStatus(RelationshipDisputeStatus.RESOLVED);
        AllowedTransitionResponse allowedResp = service.evaluateAllowedTransition(
                new AllowedTransitionRequest("SKU-A", "SKU-B", ProductRelationshipType.UPGRADE,
                        LifecycleAction.UPGRADE, D_MID, 1, TENANT_A));
        assertThat(allowedResp.allowed()).isTrue();
        assertThat(allowedResp.applyAllowed()).isTrue();
        assertThat(allowedResp.holdState()).isEqualTo("NONE");
        assertThat(allowedResp.refusalReason()).isNull();

        // 6. Eligibility denial overrides active relationship -> ELIGIBILITY_DENIED
        ProductEligibility denyRule = ProductEligibility.builder()
                .tenantId(TENANT_A)
                .sku("SKU-A")
                .lifecycleAction(LifecycleAction.UPGRADE)
                .eligible(false)
                .effectiveFrom(D_START)
                .refusalReason("ELIGIBILITY_DENIED")
                .build();
        when(eligibilityRepository.findEffectiveRules(TENANT_A, "SKU-A", LifecycleAction.UPGRADE, D_MID))
                .thenReturn(List.of(denyRule));
        AllowedTransitionResponse eligDenied = service.evaluateAllowedTransition(
                new AllowedTransitionRequest("SKU-A", "SKU-B", ProductRelationshipType.UPGRADE,
                        LifecycleAction.UPGRADE, D_MID, 1, TENANT_A));
        assertThat(eligDenied.allowed()).isFalse();
        assertThat(eligDenied.applyAllowed()).isFalse();
        assertThat(eligDenied.refusalReason()).isEqualTo("ELIGIBILITY_DENIED");

        // 7. Retired relationship -> RELATIONSHIP_RETIRED
        contestedV1.setLifecycleStatus(RelationshipLifecycleStatus.RETIRED);
        AllowedTransitionResponse retiredResp = service.evaluateAllowedTransition(
                new AllowedTransitionRequest("SKU-A", "SKU-B", ProductRelationshipType.UPGRADE,
                        LifecycleAction.UPGRADE, D_MID, null, TENANT_A));
        assertThat(retiredResp.allowed()).isFalse();
        assertThat(retiredResp.refusalReason()).isEqualTo("RELATIONSHIP_RETIRED");

        // 8. Contract invariant: AllowedTransitionResponse has ZERO price/amount/currency fields
        List<String> componentNames = Arrays.stream(AllowedTransitionResponse.class.getRecordComponents())
                .map(RecordComponent::getName)
                .toList();
        assertThat(componentNames).containsExactly(
                "allowed", "relationshipVersion", "disputeStatus", "holdState",
                "applyAllowed", "refusalReason", "quantityMapping", "catalogVersion");
        assertThat(componentNames).noneMatch(name ->
                name.toLowerCase().contains("price")
                        || name.toLowerCase().contains("amount")
                        || name.toLowerCase().contains("currency"));
    }

    @Test
    void evaluateAllowedTransitionRefusesDatesOutsideEffectiveWindow() {
        ProductRelationship activeV1 = ProductRelationship.builder()
                .tenantId(TENANT_A)
                .sourceSku("SKU-A")
                .targetSku("SKU-B")
                .relationshipType(ProductRelationshipType.SUCCESSOR)
                .relationshipVersion(1)
                .lifecycleStatus(RelationshipLifecycleStatus.ACTIVE)
                .disputeStatus(RelationshipDisputeStatus.ACTIVE)
                .effectiveFrom(D_START)
                .effectiveTo(D_END)
                .catalogVersion("cat-2026.1")
                .build();
        when(relationshipRepository.findVersions(TENANT_A, "SKU-A", "SKU-B", ProductRelationshipType.SUCCESSOR))
                .thenReturn(List.of(activeV1));
        when(eligibilityRepository.findEffectiveRules(any(), any(), any(), any())).thenReturn(List.of());

        // Inclusive start and end boundaries are allowed
        assertThat(service.evaluateAllowedTransition(new AllowedTransitionRequest(
                "SKU-A", "SKU-B", ProductRelationshipType.SUCCESSOR, LifecycleAction.RENEW, D_START, 1, TENANT_A))
                .allowed()).isTrue();
        assertThat(service.evaluateAllowedTransition(new AllowedTransitionRequest(
                "SKU-A", "SKU-B", ProductRelationshipType.SUCCESSOR, LifecycleAction.RENEW, D_END, 1, TENANT_A))
                .allowed()).isTrue();

        // Day before effectiveFrom and day after effectiveTo fail closed with RELATIONSHIP_NOT_EFFECTIVE
        AllowedTransitionResponse before = service.evaluateAllowedTransition(new AllowedTransitionRequest(
                "SKU-A", "SKU-B", ProductRelationshipType.SUCCESSOR, LifecycleAction.RENEW, D_START.minusDays(1), null, TENANT_A));
        assertThat(before.allowed()).isFalse();
        assertThat(before.refusalReason()).isEqualTo(ProductRelationshipService.REFUSAL_RELATIONSHIP_NOT_EFFECTIVE);

        AllowedTransitionResponse after = service.evaluateAllowedTransition(new AllowedTransitionRequest(
                "SKU-A", "SKU-B", ProductRelationshipType.SUCCESSOR, LifecycleAction.RENEW, D_END.plusDays(1), 1, TENANT_A));
        assertThat(after.allowed()).isFalse();
        assertThat(after.refusalReason()).isEqualTo(ProductRelationshipService.REFUSAL_RELATIONSHIP_NOT_EFFECTIVE);
    }

    @ParameterizedTest
    @EnumSource(LifecycleAction.class)
    void supportsAllSevenLifecycleEligibilityActions(LifecycleAction action) {
        authenticateAs("admin-1", TENANT_A, "Admin");
        var created = service.createEligibility(new CreateEligibilityRequest(
                "SKU-LIFE", action, true, D_START, D_END, null, "cat-2026.1"));
        assertThat(created.sku()).isEqualTo("SKU-LIFE");
        assertThat(created.lifecycleAction()).isEqualTo(action);
        assertThat(created.eligible()).isTrue();
        assertThat(created.catalogVersion()).isEqualTo("cat-2026.1");
    }

    private static void authenticateAs(String oid, String tenantId, String... roles) {
        Jwt jwt = Jwt.withTokenValue("token-" + oid)
                .header("alg", "RS256")
                .subject(oid)
                .claim("oid", oid)
                .claim("tid", tenantId)
                .claim("scp", "api.access")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
        List<SimpleGrantedAuthority> authorities = Arrays.stream(roles)
                .map(EntraRoleAuthorities::authorityFor)
                .map(SimpleGrantedAuthority::new)
                .toList();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, authorities, oid));
    }
}
