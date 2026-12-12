package com.opencrm.crm.partner;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.crm.partner.PartnerOnboardingDtos.AssignPartnerScopeRequest;
import com.opencrm.crm.partner.PartnerOnboardingDtos.OnboardPartnerRequest;
import com.opencrm.crm.partner.PartnerOnboardingDtos.PartnerAccountResponse;
import com.opencrm.crm.partner.PartnerOnboardingDtos.PartnerAccountScopeResponse;
import com.opencrm.crm.partner.PartnerOnboardingDtos.PartnerOnboardedEvent;
import com.opencrm.crm.partner.PartnerOnboardingDtos.UpdatePartnerStatusRequest;
import com.opencrm.security.test.TestTokens;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@Tag("unit")
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("DRG-496 PartnerOnboardingService unit tests")
class PartnerOnboardingServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-12T10:00:00Z");
    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final String TENANT_B = "22222222-2222-4222-8222-222222222222";

    @Mock
    private PartnerAccountRepository partnerRepository;
    @Mock
    private PartnerAccountScopeRepository scopeRepository;
    @Mock
    private PartnerAccountLookup accountLookup;
    @Mock
    private PartnerOnboardingEventPublisher eventPublisher;

    private PartnerOnboardingService service;

    @BeforeEach
    void setUp() {
        service = new PartnerOnboardingService(
                partnerRepository,
                scopeRepository,
                accountLookup,
                eventPublisher,
                Clock.fixed(NOW, ZoneOffset.UTC));
        when(partnerRepository.saveAndFlush(any(PartnerAccount.class))).thenAnswer(inv -> inv.getArgument(0));
        when(scopeRepository.saveAndFlush(any(PartnerAccountScope.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("onboardPartner creates tenant-scoped partner, assigns initial scopes, and emits PartnerOnboarded event")
    void onboardPartnerPersistsScopesAndEmitsEvent() {
        signIn(TENANT_A, "admin-oid-1");
        when(accountLookup.existsActiveOrganization(100L)).thenReturn(true);
        when(accountLookup.existsActiveOrganization(200L)).thenReturn(true);
        when(partnerRepository.existsByTenantIdAndOrganizationId(TENANT_A, 100L)).thenReturn(false);

        PartnerAccountResponse response = service.onboardPartner(new OnboardPartnerRequest(
                100L,
                "Northwind Channel Partners",
                "gold",
                PartnerStatus.ACTIVE,
                "pb-partner-gold-2026",
                "PARTNER_QUOTER",
                List.of(new AssignPartnerScopeRequest(200L, "pl-enterprise-emea"))));

        assertThat(response.tenantId()).isEqualTo(TENANT_A);
        assertThat(response.organizationId()).isEqualTo(100L);
        assertThat(response.partnerName()).isEqualTo("Northwind Channel Partners");
        assertThat(response.tier()).isEqualTo("GOLD");
        assertThat(response.status()).isEqualTo(PartnerStatus.ACTIVE);
        assertThat(response.assignedPricebookId()).isEqualTo("pb-partner-gold-2026");
        assertThat(response.partnerRole()).isEqualTo("PARTNER_QUOTER");
        assertThat(response.onboardedBy()).isEqualTo("admin-oid-1");
        assertThat(response.onboardedAt()).isEqualTo(NOW);
        assertThat(response.scopes()).hasSize(1);
        assertThat(response.scopes().getFirst().customerOrganizationId()).isEqualTo(200L);
        assertThat(response.scopes().getFirst().priceListId()).isEqualTo("pl-enterprise-emea");

        ArgumentCaptor<PartnerOnboardedEvent> eventCaptor = ArgumentCaptor.forClass(PartnerOnboardedEvent.class);
        verify(eventPublisher).publishPartnerOnboarded(eventCaptor.capture(), eq("admin-oid-1"));
        PartnerOnboardedEvent event = eventCaptor.getValue();
        assertThat(event.partnerAccountId()).isEqualTo(response.id());
        assertThat(event.tenantId()).isEqualTo(TENANT_A);
        assertThat(event.organizationId()).isEqualTo(100L);
        assertThat(event.assignedPricebookId()).isEqualTo("pb-partner-gold-2026");
        assertThat(event.scopedCustomerOrganizationIds()).containsExactly(200L);
    }

    @Test
    @DisplayName("onboardPartner rejects missing tenant claim with 403 TENANT_REQUIRED and duplicate org with 409")
    void onboardPartnerRefusesMissingTenantAndDuplicatePartner() {
        signIn(null, "admin-oid-1");
        assertThatThrownBy(() -> service.onboardPartner(new OnboardPartnerRequest(
                100L, "Partner", "SILVER", PartnerStatus.ACTIVE, null, null, List.of())))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo(PartnerOnboardingService.TENANT_REQUIRED);
                });
        verifyNoInteractions(partnerRepository, eventPublisher);

        signIn(TENANT_A, "admin-oid-1");
        when(accountLookup.existsActiveOrganization(100L)).thenReturn(true);
        when(partnerRepository.existsByTenantIdAndOrganizationId(TENANT_A, 100L)).thenReturn(true);

        assertThatThrownBy(() -> service.onboardPartner(new OnboardPartnerRequest(
                100L, "Partner", "SILVER", PartnerStatus.ACTIVE, null, null, List.of())))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo(PartnerOnboardingService.PARTNER_ALREADY_ONBOARDED);
                });
    }

    @Test
    @DisplayName("assertPartnerCanAccessAccount & assertPartnerCanAccessPriceList enforce strict partner scoping")
    void partnerScopingEnforcesScopedAccountsAndAssignedPriceListsOnly() {
        UUID partnerId = UUID.randomUUID();
        PartnerAccount activePartner = PartnerAccount.builder()
                .id(partnerId)
                .tenantId(TENANT_A)
                .organizationId(100L)
                .partnerName("Northwind Partners")
                .tier("GOLD")
                .status(PartnerStatus.ACTIVE)
                .assignedPricebookId("pb-gold")
                .partnerRole("PARTNER_QUOTER")
                .onboardedBy("admin-1")
                .onboardedAt(NOW)
                .createdAt(NOW)
                .updatedAt(NOW)
                .build();
        PartnerAccountScope scopedCustomer = PartnerAccountScope.builder()
                .id(UUID.randomUUID())
                .tenantId(TENANT_A)
                .partnerAccountId(partnerId)
                .customerOrganizationId(200L)
                .priceListId("pl-custom-200")
                .assignedBy("admin-1")
                .assignedAt(NOW)
                .createdAt(NOW)
                .build();

        when(partnerRepository.findByIdAndTenantId(partnerId, TENANT_A)).thenReturn(Optional.of(activePartner));
        when(partnerRepository.findByIdAndTenantId(partnerId, TENANT_B)).thenReturn(Optional.empty());
        when(scopeRepository.findByTenantIdAndPartnerAccountIdAndCustomerOrganizationId(TENANT_A, partnerId, 200L))
                .thenReturn(Optional.of(scopedCustomer));
        when(scopeRepository.findByTenantIdAndPartnerAccountIdAndCustomerOrganizationId(TENANT_A, partnerId, 999L))
                .thenReturn(Optional.empty());
        when(scopeRepository.findByTenantIdAndPartnerAccountIdOrderByAssignedAtAscIdAsc(TENANT_A, partnerId))
                .thenReturn(List.of(scopedCustomer));

        // Scoped account succeeds
        PartnerAccountScopeResponse allowedScope = service.assertPartnerCanAccessAccount(TENANT_A, partnerId, 200L);
        assertThat(allowedScope.customerOrganizationId()).isEqualTo(200L);

        // Unscoped account refused 403
        assertThatThrownBy(() -> service.assertPartnerCanAccessAccount(TENANT_A, partnerId, 999L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo(PartnerOnboardingService.PARTNER_ACCOUNT_OUT_OF_SCOPE);
                });

        // Foreign tenant refused 403
        assertThatThrownBy(() -> service.assertPartnerCanAccessAccount(TENANT_B, partnerId, 200L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo(PartnerOnboardingService.PARTNER_ACCESS_DENIED);
                });

        // Assigned pricebook & scope price list pass; unassigned price list fails 403
        service.assertPartnerCanAccessPriceList(TENANT_A, partnerId, "pb-gold");
        service.assertPartnerCanAccessPriceList(TENANT_A, partnerId, "pl-custom-200");
        assertThatThrownBy(() -> service.assertPartnerCanAccessPriceList(TENANT_A, partnerId, "pb-direct-enterprise"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo(PartnerOnboardingService.PARTNER_PRICE_LIST_OUT_OF_SCOPE);
                });

        // Suspended partner loses access immediately
        activePartner.setStatus(PartnerStatus.SUSPENDED);
        assertThatThrownBy(() -> service.assertPartnerCanAccessAccount(TENANT_A, partnerId, 200L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo(PartnerOnboardingService.PARTNER_NOT_ACTIVE);
                });
        assertThatThrownBy(() -> service.assertPartnerCanAccessPriceList(TENANT_A, partnerId, "pb-gold"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo(PartnerOnboardingService.PARTNER_NOT_ACTIVE);
                });
    }

    @Test
    @DisplayName("foreign tenant getPartner returns 404 and offboarded partner cannot be reactivated")
    void foreignTenantGets404AndOffboardedStatusIsTerminal() {
        UUID partnerId = UUID.randomUUID();
        PartnerAccount offboarded = PartnerAccount.builder()
                .id(partnerId)
                .tenantId(TENANT_A)
                .organizationId(100L)
                .partnerName("Retired Partner")
                .tier("SILVER")
                .status(PartnerStatus.OFFBOARDED)
                .partnerRole("PARTNER_QUOTER")
                .onboardedBy("admin-1")
                .onboardedAt(NOW)
                .createdAt(NOW)
                .updatedAt(NOW)
                .build();
        when(partnerRepository.findByIdAndTenantId(partnerId, TENANT_A)).thenReturn(Optional.of(offboarded));
        when(partnerRepository.findByIdAndTenantId(partnerId, TENANT_B)).thenReturn(Optional.empty());

        signIn(TENANT_B, "user-b");
        assertThatThrownBy(() -> service.getPartner(partnerId))
                .isInstanceOf(ResourceNotFoundException.class);

        signIn(TENANT_A, "admin-a");
        assertThatThrownBy(() -> service.updateStatus(partnerId, new UpdatePartnerStatusRequest(PartnerStatus.ACTIVE)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo(PartnerOnboardingService.INVALID_PARTNER_STATUS_TRANSITION);
                });
    }

    private static void signIn(String tenantId, String oid) {
        Jwt.Builder builder = Jwt.withTokenValue("test-token")
                .header("alg", "none")
                .issuer(TestTokens.ISSUER)
                .subject(oid)
                .claim("oid", oid)
                .issuedAt(NOW)
                .expiresAt(NOW.plusSeconds(300));
        if (tenantId != null) {
            builder.claim("tid", tenantId);
        }
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(builder.build(), List.of()));
    }
}
