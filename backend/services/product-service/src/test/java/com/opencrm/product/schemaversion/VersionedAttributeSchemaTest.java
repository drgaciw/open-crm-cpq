package com.opencrm.product.schemaversion;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.product.attribute.AttributeDataType;
import com.opencrm.product.schemaversion.VersionedSchemaDtos.AttributeConstraintDef;
import com.opencrm.product.schemaversion.VersionedSchemaDtos.BreakingChangeReportDto;
import com.opencrm.product.schemaversion.VersionedSchemaDtos.CategoryConstraintLayer;
import com.opencrm.product.schemaversion.VersionedSchemaDtos.PinSchemaReleaseRequest;
import com.opencrm.product.schemaversion.VersionedSchemaDtos.ResolvedAttributeField;
import com.opencrm.product.schemaversion.VersionedSchemaDtos.ResolvedAttributeSchemaDto;
import com.opencrm.product.schemaversion.VersionedSchemaDtos.SkuAttributeUsage;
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
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-419 (A2.1..A2.2): Versioned attribute schemas, narrowing-only inheritance & 12-SKU breaking-change gate")
class VersionedAttributeSchemaTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final Instant NOW = Instant.parse("2026-12-12T15:00:00Z");

    private AttributeSchemaReleaseRepository releaseRepo;
    private AttributeSchemaVersioningService service;
    private Map<String, AttributeSchemaRelease> store;

    @BeforeEach
    void setUp() {
        releaseRepo = mock(AttributeSchemaReleaseRepository.class);
        store = new LinkedHashMap<>();
        when(releaseRepo.save(any(AttributeSchemaRelease.class))).thenAnswer(inv -> {
            AttributeSchemaRelease r = inv.getArgument(0);
            store.put(r.getTenantId() + "|" + r.getReleaseId(), r);
            return r;
        });
        when(releaseRepo.findByTenantIdAndReleaseIdAndDeletedFalseOrderBySchemaVersionDesc(any(), any()))
                .thenAnswer(inv -> {
                    AttributeSchemaRelease r = store.get(inv.getArgument(0) + "|" + inv.getArgument(1));
                    return r == null ? List.of() : List.of(r);
                });
        service = new AttributeSchemaVersioningService(releaseRepo, Clock.fixed(NOW, ZoneOffset.UTC));
        signIn("admin-1", TENANT_A, "Admin");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("A2.1: Child narrows parent required enum with inherited provenance; widening options or relaxing required=true rejected with exact attribute path")
    void a2_1_narrowingOnlyInheritancePreservesProvenanceAndRejectsWideningOrRelaxation() {
        CategoryConstraintLayer parent = new CategoryConstraintLayer(100L, "SaaS", 0, List.of(
                new AttributeConstraintDef("deployment_tier", AttributeDataType.ENUM, true,
                        List.of("STANDARD", "ENTERPRISE", "GOV_CLOUD"), List.of("seat"), "STANDARD"),
                new AttributeConstraintDef("region_note", AttributeDataType.STRING, false,
                        List.of(), List.of(), "NA"),
                new AttributeConstraintDef("min_seats", AttributeDataType.NUMBER, true,
                        List.of(), List.of("seat"), "1"),
                new AttributeConstraintDef("fedramp_ready", AttributeDataType.BOOLEAN, false,
                        List.of(), List.of(), "false"),
                new AttributeConstraintDef("eol_date", AttributeDataType.DATE, false,
                        List.of(), List.of(), "2028-12-31"),
                new AttributeConstraintDef("list_fee", AttributeDataType.MONEY, false,
                        List.of(), List.of("USD"), "0.00")));
        CategoryConstraintLayer validChild = new CategoryConstraintLayer(200L, "Commercial SaaS", 1, List.of(
                new AttributeConstraintDef("deployment_tier", AttributeDataType.ENUM, true,
                        List.of("STANDARD", "ENTERPRISE"), List.of("seat"), "STANDARD")));

        ResolvedAttributeSchemaDto resolved = service.resolveHierarchy("2026.1", 1, 200L, List.of(parent, validChild));
        assertThat(resolved.fields()).extracting(ResolvedAttributeField::dataType)
                .containsExactlyInAnyOrder(
                        AttributeDataType.ENUM, AttributeDataType.STRING, AttributeDataType.NUMBER,
                        AttributeDataType.BOOLEAN, AttributeDataType.DATE, AttributeDataType.MONEY);
        ResolvedAttributeField tierField = resolved.fields().stream()
                .filter(f -> "deployment_tier".equals(f.attributeKey())).findFirst().orElseThrow();
        assertThat(tierField.required()).isTrue();
        assertThat(tierField.inheritedFromCategoryId()).isEqualTo(100L);
        assertThat(tierField.sourceLevel()).isZero();
        assertThat(tierField.narrowedByCategoryId()).isEqualTo(200L);
        assertThat(tierField.allowedEnumCodes()).containsExactly("STANDARD", "ENTERPRISE");

        // Attempt to WIDEN child enum options with "UNAPPROVED_TIER" -> rejected with exact attribute path
        CategoryConstraintLayer wideningChild = new CategoryConstraintLayer(201L, "Bad Widening", 1, List.of(
                new AttributeConstraintDef("deployment_tier", AttributeDataType.ENUM, true,
                        List.of("STANDARD", "UNAPPROVED_TIER"), List.of("seat"), "STANDARD")));
        assertThatThrownBy(() -> service.resolveHierarchy("2026.1", 1, 201L, List.of(parent, wideningChild)))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo(AttributeSchemaVersioningService.INCOMPATIBLE_SCHEMA_OVERRIDE);
                    assertThat(ex.getMessage()).contains("attributes.deployment_tier.allowedEnumCodes");
                });

        // Attempt to RELAX parent required=true -> false -> rejected with exact attribute path
        CategoryConstraintLayer relaxingChild = new CategoryConstraintLayer(202L, "Bad Relaxing", 1, List.of(
                new AttributeConstraintDef("deployment_tier", AttributeDataType.ENUM, false,
                        List.of("STANDARD"), List.of("seat"), "STANDARD")));
        assertThatThrownBy(() -> service.resolveHierarchy("2026.1", 1, 202L, List.of(parent, relaxingChild)))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo(AttributeSchemaVersioningService.INCOMPATIBLE_SCHEMA_OVERRIDE);
                    assertThat(ex.getMessage()).contains("attributes.deployment_tier.required");
                });
    }

    @Test
    @DisplayName("A2.2: Removing enum value referenced by 12 SKUs & changing billing unit seat->pack lists ALL 12 SKUs, blocks promotion until retained + pricing coverage verified, while prior release keeps seat")
    void a2_2_breakingChangeBlocksPromotionListingAll12SkusWhileHistoricalReleaseRetainsOriginalUnits() {
        // Pin release 2026.1 with LEGACY enum value & "seat" billing unit
        CategoryConstraintLayer rel1Layer = new CategoryConstraintLayer(100L, "SaaS", 0, List.of(
                new AttributeConstraintDef("edition", AttributeDataType.ENUM, true,
                        List.of("LEGACY", "PRO", "ENTERPRISE"), List.of("seat"), "PRO")));
        ResolvedAttributeSchemaDto pinnedV1 = service.pinRelease(new PinSchemaReleaseRequest(
                "rel-2026.1", 100L, List.of(rel1Layer), null, List.of(), Set.of(), true));
        assertThat(pinnedV1.releaseId()).isEqualTo("rel-2026.1");

        // 12 SKUs reference enum "LEGACY" and unit "seat"
        List<SkuAttributeUsage> twelveSkus = new ArrayList<>();
        Set<String> allTwelveNames = new java.util.LinkedHashSet<>();
        for (int i = 1; i <= 12; i++) {
            String sku = String.format("SKU-LEGACY-%02d", i);
            allTwelveNames.add(sku);
            twelveSkus.add(new SkuAttributeUsage((long) i, sku, "edition", "LEGACY", "seat", "rel-2026.1"));
        }

        // Candidate release 2026.2 removes "LEGACY" enum and changes billing unit seat -> pack
        CategoryConstraintLayer rel2Layer = new CategoryConstraintLayer(100L, "SaaS", 0, List.of(
                new AttributeConstraintDef("edition", AttributeDataType.ENUM, true,
                        List.of("PRO", "ENTERPRISE"), List.of("pack"), "PRO")));

        // 1. Promotion without migration/retention & pricing coverage MUST block listing ALL 12 affected SKUs
        assertThatThrownBy(() -> service.pinRelease(new PinSchemaReleaseRequest(
                "rel-2026.2", 100L, List.of(rel2Layer), "rel-2026.1", twelveSkus, Set.of(), false)))
                .isInstanceOfSatisfying(SchemaPromotionBlockedException.class, ex -> {
                    BreakingChangeReportDto report = ex.getReport();
                    assertThat(report.hasBreakingChanges()).isTrue();
                    assertThat(report.promotionBlocked()).isTrue();
                    assertThat(report.affectedSkuCount()).isEqualTo(12);
                    assertThat(report.affectedSkus()).containsExactlyInAnyOrderElementsOf(allTwelveNames);
                    assertThat(report.findings()).anyMatch(f -> "ENUM_VALUE_REMOVED".equals(f.changeType()));
                    assertThat(report.findings()).anyMatch(f -> "BILLING_UNIT_CHANGED".equals(f.changeType()));
                });

        // 2. Retaining all 12 SKUs on prior release WITHOUT pricing coverage STILL blocks
        assertThatThrownBy(() -> service.pinRelease(new PinSchemaReleaseRequest(
                "rel-2026.2", 100L, List.of(rel2Layer), "rel-2026.1", twelveSkus, allTwelveNames, false)))
                .isInstanceOf(SchemaPromotionBlockedException.class);

        // 3. Retaining all 12 SKUs on prior release WITH compatible pricing coverage succeeds
        ResolvedAttributeSchemaDto pinnedV2 = service.pinRelease(new PinSchemaReleaseRequest(
                "rel-2026.2", 100L, List.of(rel2Layer), "rel-2026.1", twelveSkus, allTwelveNames, true));
        assertThat(pinnedV2.fields().getFirst().allowedUnits()).containsExactly("pack");

        // 4. Historical release rel-2026.1 STILL resolves original enum "LEGACY" and unit "seat"!
        ResolvedAttributeSchemaDto historicalV1 = service.getPinnedRelease("rel-2026.1");
        assertThat(historicalV1.fields().getFirst().allowedEnumCodes()).contains("LEGACY");
        assertThat(historicalV1.fields().getFirst().allowedUnits()).containsExactly("seat");
    }

    private static void signIn(String oid, String tenantId, String... roles) {
        Jwt jwt = Jwt.withTokenValue("tok-" + oid).header("alg", "none").subject(oid)
                .claim("oid", oid).claim("tid", tenantId).issuedAt(NOW).expiresAt(NOW.plusSeconds(3600)).build();
        List<SimpleGrantedAuthority> auths = java.util.Arrays.stream(roles)
                .map(EntraRoleAuthorities::authorityFor).map(SimpleGrantedAuthority::new).toList();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, auths, oid));
    }
}
