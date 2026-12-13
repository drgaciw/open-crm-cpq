package com.opencrm.product.familyoffer;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.product.familyoffer.FamilyOfferDtos.ChannelOfferDto;
import com.opencrm.product.familyoffer.FamilyOfferDtos.ChannelOfferSearchRequest;
import com.opencrm.product.familyoffer.FamilyOfferDtos.CreateChannelOfferRequest;
import com.opencrm.product.familyoffer.FamilyOfferDtos.CreateFamilyRequest;
import com.opencrm.product.familyoffer.FamilyOfferDtos.CreateVariantRequest;
import com.opencrm.product.familyoffer.FamilyOfferDtos.LegacyMigrationResultDto;
import com.opencrm.product.familyoffer.FamilyOfferDtos.LegacyProductMigrationRequest;
import com.opencrm.product.familyoffer.FamilyOfferDtos.OfferSelectionRequest;
import com.opencrm.product.familyoffer.FamilyOfferDtos.OfferSelectionResultDto;
import com.opencrm.product.familyoffer.FamilyOfferDtos.ProductFamilyDto;
import com.opencrm.product.familyoffer.FamilyOfferDtos.SellableVariantDto;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-1065 (N3.1..N3.2): Product families, sellable variants, independent dated channel offers & legacy default-offer migration")
class FamilyVariantOfferServiceTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final Instant NOW = Instant.parse("2026-12-13T12:00:00Z");

    private ProductFamilyRepository familyRepo;
    private ProductSellableVariantRepository variantRepo;
    private ProductChannelOfferRepository offerRepo;
    private FamilyVariantOfferService service;

    private final AtomicLong seq = new AtomicLong(100);
    private Map<Long, ProductFamily> families;
    private Map<Long, ProductSellableVariant> variants;
    private Map<Long, ProductChannelOffer> offers;

    @BeforeEach
    void setUp() {
        familyRepo = mock(ProductFamilyRepository.class);
        variantRepo = mock(ProductSellableVariantRepository.class);
        offerRepo = mock(ProductChannelOfferRepository.class);
        families = new LinkedHashMap<>();
        variants = new LinkedHashMap<>();
        offers = new LinkedHashMap<>();

        when(familyRepo.save(any(ProductFamily.class))).thenAnswer(inv -> {
            ProductFamily f = inv.getArgument(0);
            if (f.getId() == null) f.setId(seq.incrementAndGet());
            families.put(f.getId(), f);
            return f;
        });
        when(familyRepo.findByIdAndTenantIdAndDeletedFalse(any(), any())).thenAnswer(inv ->
                Optional.ofNullable(families.get(inv.getArgument(0)))
                        .filter(f -> inv.getArgument(1).equals(f.getTenantId()) && !f.isDeleted()));
        when(familyRepo.findByTenantIdAndFamilyCodeAndDeletedFalse(any(), any())).thenAnswer(inv ->
                families.values().stream()
                        .filter(f -> inv.getArgument(0).equals(f.getTenantId())
                                && inv.getArgument(1).equals(f.getFamilyCode()) && !f.isDeleted())
                        .findFirst());

        when(variantRepo.save(any(ProductSellableVariant.class))).thenAnswer(inv -> {
            ProductSellableVariant v = inv.getArgument(0);
            if (v.getId() == null) v.setId(seq.incrementAndGet());
            variants.put(v.getId(), v);
            return v;
        });
        when(variantRepo.findByIdAndTenantIdAndDeletedFalse(any(), any())).thenAnswer(inv ->
                Optional.ofNullable(variants.get(inv.getArgument(0)))
                        .filter(v -> inv.getArgument(1).equals(v.getTenantId()) && !v.isDeleted()));
        when(variantRepo.findByTenantIdAndFamilyIdAndAxisSignatureAndDeletedFalse(any(), any(), any())).thenAnswer(inv ->
                variants.values().stream()
                        .filter(v -> inv.getArgument(0).equals(v.getTenantId())
                                && inv.getArgument(1).equals(v.getFamilyId())
                                && inv.getArgument(2).equals(v.getAxisSignature()) && !v.isDeleted())
                        .findFirst());
        when(variantRepo.findByTenantIdAndSkuAndDeletedFalse(any(), any())).thenAnswer(inv ->
                variants.values().stream()
                        .filter(v -> inv.getArgument(0).equals(v.getTenantId())
                                && inv.getArgument(1).equals(v.getSku()) && !v.isDeleted())
                        .findFirst());

        when(offerRepo.save(any(ProductChannelOffer.class))).thenAnswer(inv -> {
            ProductChannelOffer o = inv.getArgument(0);
            if (o.getId() == null) o.setId(seq.incrementAndGet());
            offers.put(o.getId(), o);
            return o;
        });
        when(offerRepo.findByIdAndTenantIdAndDeletedFalse(any(), any())).thenAnswer(inv ->
                Optional.ofNullable(offers.get(inv.getArgument(0)))
                        .filter(o -> inv.getArgument(1).equals(o.getTenantId()) && !o.isDeleted()));
        when(offerRepo.findByTenantIdAndChannelAndMarketAndDeletedFalse(any(), any(), any())).thenAnswer(inv ->
                offers.values().stream()
                        .filter(o -> inv.getArgument(0).equals(o.getTenantId())
                                && inv.getArgument(1).equals(o.getChannel())
                                && inv.getArgument(2).equals(o.getMarket()) && !o.isDeleted())
                        .toList());
        when(offerRepo.findByTenantIdAndVariantIdAndOfferCodeAndOfferVersionAndDeletedFalse(any(), any(), any(), any()))
                .thenAnswer(inv -> offers.values().stream()
                        .filter(o -> inv.getArgument(0).equals(o.getTenantId())
                                && inv.getArgument(1).equals(o.getVariantId())
                                && inv.getArgument(2).equals(o.getOfferCode())
                                && inv.getArgument(3).equals(o.getOfferVersion()) && !o.isDeleted())
                        .findFirst());

        service = new FamilyVariantOfferService(familyRepo, variantRepo, offerRepo, Clock.fixed(NOW, ZoneOffset.UTC));
        signIn("admin-1", TENANT_A, "Admin");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("N3.1: Withdrawing DEALER offer at cutoff keeps DIRECT uninterrupted, blocks new DEALER sales, preserves prior dealer commitments, and leaks zero dealer priceBook/terms or duplicate fulfillment items into DIRECT")
    void n3_1_dealerWithdrawalIsolatesDirectPreservesPriorDealerCommitmentsAndBlocksUnauthorizedPartners() {
        ProductFamilyDto family = service.createFamily(new CreateFamilyRequest(
                "FAM-CRM-SEAT", "CRM Seat Family",
                Map.of("category", "SaaS"), List.of("edition", "deployment")));

        SellableVariantDto variant = service.createVariant(new CreateVariantRequest(
                family.id(), "SKU-SEAT-PRO", "FULF-SEAT-PRO", "ORD-SEAT-PRO",
                Map.of("edition", "PRO", "deployment", "CLOUD")));

        ChannelOfferDto directOffer = service.createChannelOffer(new CreateChannelOfferRequest(
                variant.id(), "OFFER-DIRECT-PRO", "DIRECT", "US", "ANNUAL_NET30", "CORE_DIRECT",
                Map.of("en-US", "Pro Seat Direct"), "PB-DIRECT-USD",
                LocalDate.of(2026, 1, 1), null, false, Set.of()));

        ChannelOfferDto dealerOffer = service.createChannelOffer(new CreateChannelOfferRequest(
                variant.id(), "OFFER-DEALER-PRO", "DEALER", "US", "DEALER_NET60", "CHANNEL_GOLD",
                Map.of("en-US", "Pro Seat Dealer"), "PB-DEALER-USD",
                LocalDate.of(2026, 1, 1), null, true, Set.of("DEALER-ACME")));

        // Unauthorized dealer account refused BEFORE cutoff
        assertThatThrownBy(() -> service.selectOffer(new OfferSelectionRequest(
                dealerOffer.id(), "DEALER", "DEALER-UNAUTHORIZED", LocalDate.of(2026, 12, 15), false, null)))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(ex.getErrorCode()).isEqualTo(FamilyVariantOfferService.ERR_PARTNER_ACCOUNT_NOT_AUTHORIZED);
                });

        // Withdraw ONLY the DEALER offer at cutoff 2026-12-31
        ChannelOfferDto withdrawnDealer = service.withdrawOffer(dealerOffer.id(), LocalDate.of(2026, 12, 31));
        assertThat(withdrawnDealer.status()).isEqualTo("WITHDRAWN");
        assertThat(withdrawnDealer.effectiveTo()).isEqualTo(LocalDate.of(2026, 12, 31));

        LocalDate afterCutoff = LocalDate.of(2027, 1, 5);

        // 1. DIRECT catalog search after cutoff returns ONLY the 1 DIRECT offer — zero dealer priceBookRef/terms or duplicate fulfillment items
        List<ChannelOfferDto> directSearch = service.searchOffers(
                new ChannelOfferSearchRequest("DIRECT", "US", "CUST-1", afterCutoff));
        assertThat(directSearch).hasSize(1);
        assertThat(directSearch.getFirst().offerCode()).isEqualTo("OFFER-DIRECT-PRO");
        assertThat(directSearch.getFirst().priceBookRef()).isEqualTo("PB-DIRECT-USD");
        assertThat(directSearch.getFirst().termCode()).isEqualTo("ANNUAL_NET30");
        assertThat(directSearch.getFirst().fulfillmentIdentity()).isEqualTo("FULF-SEAT-PRO");

        // DIRECT selection succeeds uninterrupted
        OfferSelectionResultDto directSel = service.selectOffer(new OfferSelectionRequest(
                directOffer.id(), "DIRECT", "CUST-1", afterCutoff, false, null));
        assertThat(directSel.permitted()).isTrue();
        assertThat(directSel.fulfillmentIdentity()).isEqualTo("FULF-SEAT-PRO");
        assertThat(directSel.priceBookRef()).isEqualTo("PB-DIRECT-USD");

        // 2. New DEALER sales are blocked after cutoff (and absent from dealer search)
        assertThat(service.searchOffers(new ChannelOfferSearchRequest("DEALER", "US", "DEALER-ACME", afterCutoff)))
                .isEmpty();
        OfferSelectionResultDto newDealerBlocked = service.selectOffer(new OfferSelectionRequest(
                dealerOffer.id(), "DEALER", "DEALER-ACME", afterCutoff, false, null));
        assertThat(newDealerBlocked.permitted()).isFalse();
        assertThat(newDealerBlocked.errorCode()).isEqualTo(FamilyVariantOfferService.ERR_OFFER_WITHDRAWN_OR_EXPIRED);

        // 3. Prior dealer commitment retains pinned offerVersion=1, terms, and PB-DEALER-USD after cutoff!
        OfferSelectionResultDto priorDealer = service.selectOffer(new OfferSelectionRequest(
                dealerOffer.id(), "DEALER", "DEALER-ACME", afterCutoff, true, 1));
        assertThat(priorDealer.permitted()).isTrue();
        assertThat(priorDealer.resolvedOfferVersion()).isEqualTo(1);
        assertThat(priorDealer.priceBookRef()).isEqualTo("PB-DEALER-USD");
        assertThat(priorDealer.offer().termCode()).isEqualTo("DEALER_NET60");
        assertThat(priorDealer.fulfillmentIdentity()).isEqualTo("FULF-SEAT-PRO");
    }

    @Test
    @DisplayName("N3.2: Duplicate variant-axis combination rejected (409 DUPLICATE_VARIANT_AXES with conflicting ID & SKU); legacy single-SKU migration resolves deterministically to 1 DEFAULT_DIRECT offer")
    void n3_2_duplicateVariantAxesRejectedAndLegacyMigrationDeterministicWithUnchangedIdentifiers() {
        ProductFamilyDto family = service.createFamily(new CreateFamilyRequest(
                "FAM-ANALYTICS", "Analytics Family",
                Map.of("type", "ADDON"), List.of("edition", "regionTier")));

        SellableVariantDto v1 = service.createVariant(new CreateVariantRequest(
                family.id(), "SKU-AN-ENT-NA", "FULF-AN-1", "ORD-AN-1",
                Map.of("edition", "ENTERPRISE", "regionTier", "NA")));

        // Duplicate axis combination (even with different map insertion order!) -> 409 DUPLICATE_VARIANT_AXES
        Map<String, String> reversedAxes = new LinkedHashMap<>();
        reversedAxes.put("regionTier", "NA");
        reversedAxes.put("edition", "ENTERPRISE");

        assertThatThrownBy(() -> service.createVariant(new CreateVariantRequest(
                family.id(), "SKU-AN-ENT-NA-DUP", "FULF-AN-2", "ORD-AN-2", reversedAxes)))
                .isInstanceOfSatisfying(DuplicateVariantAxesException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo(DuplicateVariantAxesException.ERROR_CODE);
                    assertThat(ex.getConflictingVariantId()).isEqualTo(v1.id());
                    assertThat(ex.getConflictingSku()).isEqualTo("SKU-AN-ENT-NA");
                });

        // Legacy single-SKU migration -> deterministic single DEFAULT_DIRECT offer with unchanged SKU & identifiers
        LegacyProductMigrationRequest req = new LegacyProductMigrationRequest(
                9001L, "SKU-LEGACY-9001", "Legacy Classic Seat",
                "FULF-LEG-9001", "ORD-LEG-9001", "US", "PB-DEFAULT-USD", LocalDate.of(2025, 1, 1));

        LegacyMigrationResultDto first = service.migrateLegacySingleSku(req);
        assertThat(first.idempotentReplay()).isFalse();
        assertThat(first.variant().sku()).isEqualTo("SKU-LEGACY-9001");
        assertThat(first.variant().fulfillmentIdentity()).isEqualTo("FULF-LEG-9001");
        assertThat(first.variant().orderIdentifier()).isEqualTo("ORD-LEG-9001");
        assertThat(first.defaultOffer().offerCode()).isEqualTo(FamilyVariantOfferService.DEFAULT_DIRECT_OFFER_CODE);
        assertThat(first.defaultOffer().channel()).isEqualTo("DIRECT");

        // Replay migration -> idempotent with identical IDs & identifiers
        LegacyMigrationResultDto replay = service.migrateLegacySingleSku(req);
        assertThat(replay.idempotentReplay()).isTrue();
        assertThat(replay.family().id()).isEqualTo(first.family().id());
        assertThat(replay.variant().id()).isEqualTo(first.variant().id());
        assertThat(replay.defaultOffer().id()).isEqualTo(first.defaultOffer().id());
        assertThat(replay.variant().fulfillmentIdentity()).isEqualTo("FULF-LEG-9001");
        assertThat(replay.variant().orderIdentifier()).isEqualTo("ORD-LEG-9001");
    }

    private static void signIn(String oid, String tenantId, String... roles) {
        Jwt jwt = Jwt.withTokenValue("tok-" + oid).header("alg", "none").subject(oid)
                .claim("oid", oid).claim("tid", tenantId).issuedAt(NOW).expiresAt(NOW.plusSeconds(3600)).build();
        List<SimpleGrantedAuthority> auths = java.util.Arrays.stream(roles)
                .map(EntraRoleAuthorities::authorityFor).map(SimpleGrantedAuthority::new).toList();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, auths, oid));
    }
}
