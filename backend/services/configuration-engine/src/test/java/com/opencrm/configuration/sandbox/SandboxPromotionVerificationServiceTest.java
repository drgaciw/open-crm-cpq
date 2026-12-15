package com.opencrm.configuration.sandbox;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.configuration.sandbox.SandboxPromotionDtos.CandidatePackageRelease;
import com.opencrm.configuration.sandbox.SandboxPromotionDtos.ComponentOptionRule;
import com.opencrm.configuration.sandbox.SandboxPromotionDtos.OptionGroupSpec;
import com.opencrm.configuration.sandbox.SandboxPromotionDtos.PromotionApprovalRequest;
import com.opencrm.configuration.sandbox.SandboxPromotionDtos.PromotionDecisionRecord;
import com.opencrm.configuration.sandbox.SandboxPromotionDtos.RepresentativeScenario;
import com.opencrm.configuration.sandbox.SandboxPromotionDtos.RuleKind;
import com.opencrm.configuration.sandbox.SandboxPromotionDtos.SandboxPromotionVerificationResult;
import com.opencrm.configuration.sandbox.SandboxPromotionDtos.ScenarioVerificationSummary;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("unit")
@DisplayName("DRG-315 (Catalog A8.1): Sandbox pre-promotion configuration checks & independent reviewer separation")
class SandboxPromotionVerificationServiceTest {

    private static final String TENANT = "tenant-sandbox-1";
    private static final String OTHER_TENANT = "tenant-sandbox-2";
    private static final String OFFER = "OFFER-ENT-SUITE";
    private static final Instant NOW = Instant.parse("2026-12-13T12:00:00Z");

    private SandboxPromotionVerificationService service;

    @BeforeEach
    void setUp() {
        service = new SandboxPromotionVerificationService(Clock.fixed(NOW, ZoneOffset.UTC));
        service.registerActiveRelease(TENANT, OFFER, "REL-2026.1");
        service.registerActiveRelease(OTHER_TENANT, OFFER, "REL-OTHER-1.0");
    }

    @Test
    @DisplayName("A8.1: contradictory REQUIRES + EXCLUDES on same component reports exact path & rule IDs, blocks promotion, and preserves active release")
    void contradictoryRequireAndExcludeBlocksPromotionAndPreservesActiveRelease() {
        CandidatePackageRelease broken = new CandidatePackageRelease(
                "REL-2026.2-RC1",
                OFFER,
                TENANT,
                List.of("suite/core", "suite/addon-analytics"),
                Set.of("suite/core", "suite/addon-analytics"),
                List.of(new OptionGroupSpec(
                        "GRP-ADDONS", "suite/addons", 1, 2,
                        List.of("suite/addon-analytics"), List.of("suite/addon-analytics"),
                        true, true)),
                List.of(
                        new ComponentOptionRule("RULE-REQ-101", "suite/core", RuleKind.REQUIRES, "suite/addon-analytics"),
                        new ComponentOptionRule("RULE-EXCL-202", "suite/core", RuleKind.EXCLUDES, "suite/addon-analytics")),
                List.of(new RepresentativeScenario("SCEN-1", OFFER, "Enterprise baseline", List.of("suite/core"))),
                "admin-proposer-1");

        SandboxPromotionVerificationResult result = service.verifyCandidate(broken);

        assertThat(result.promotionAllowed()).isFalse();
        assertThat(result.activeReleasePreserved()).isTrue();
        assertThat(result.activeReleaseIdBefore()).isEqualTo("REL-2026.1");
        assertThat(result.activeReleaseIdAfter()).isEqualTo("REL-2026.1");
        assertThat(result.failures()).anySatisfy(failure -> {
            assertThat(failure.failureCode()).isEqualTo(SandboxPromotionVerificationService.FAIL_CONTRADICTORY_REQUIRE_EXCLUDE);
            assertThat(failure.componentPath()).isEqualTo("suite/addon-analytics");
            assertThat(failure.conflictingRuleIds()).containsExactlyInAnyOrder("RULE-REQ-101", "RULE-EXCL-202");
        });

        // Attempting to approve a blocked candidate MUST fail closed and keep REL-2026.1 active
        assertThatThrownBy(() -> service.approveAndPromote(new PromotionApprovalRequest(
                TENANT, OFFER, "REL-2026.2-RC1", result.verificationId(),
                "dealdesk-approver-1", Set.of(EntraRoleAuthorities.authorityFor("DealDesk")))))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo(SandboxPromotionVerificationService.ERR_PROMOTION_BLOCKED);
                });
        assertThat(service.activeRelease(TENANT, OFFER)).contains("REL-2026.1");
    }

    @Test
    @DisplayName("A8.1: scoped REQUIRES contradicted by global EXCLUDES reports exact path & rule IDs and blocks promotion")
    void scopedRequireAndGlobalExcludeBlocksPromotionAndPreservesActiveRelease() {
        CandidatePackageRelease broken = new CandidatePackageRelease(
                "REL-2026.2-RC1B",
                OFFER,
                TENANT,
                List.of("suite/core", "suite/addon-legacy"),
                Set.of("suite/core", "suite/addon-legacy"),
                List.of(new OptionGroupSpec(
                        "GRP-CORE", "suite/core-group", 1, 1,
                        List.of("suite/core"), List.of("suite/core"),
                        true, true)),
                List.of(
                        new ComponentOptionRule("RULE-REQ-LEGACY", "suite/core", RuleKind.REQUIRES, "suite/addon-legacy"),
                        new ComponentOptionRule("RULE-EXCL-GLOBAL", "*", RuleKind.EXCLUDES, "suite/addon-legacy")),
                List.of(new RepresentativeScenario("SCEN-1", OFFER, "Enterprise baseline", List.of("suite/core"))),
                "admin-proposer-1");

        SandboxPromotionVerificationResult result = service.verifyCandidate(broken);

        assertThat(result.promotionAllowed()).isFalse();
        assertThat(result.activeReleasePreserved()).isTrue();
        assertThat(result.failures()).anySatisfy(failure -> {
            assertThat(failure.failureCode()).isEqualTo(SandboxPromotionVerificationService.FAIL_CONTRADICTORY_REQUIRE_EXCLUDE);
            assertThat(failure.componentPath()).isEqualTo("suite/addon-legacy");
            assertThat(failure.conflictingRuleIds()).containsExactlyInAnyOrder("RULE-REQ-LEGACY", "RULE-EXCL-GLOBAL");
        });
        assertThat(service.activeRelease(TENANT, OFFER)).contains("REL-2026.1");
    }

    @Test
    @DisplayName("A8.1: option default excluded by rule cannot satisfy minCardinality, reports exact path & rule IDs, and preserves active release")
    void defaultExcludedByRuleBelowMinCardinalityBlocksPromotion() {
        CandidatePackageRelease badDefault = new CandidatePackageRelease(
                "REL-2026.2-RC2",
                OFFER,
                TENANT,
                List.of("suite/core", "suite/region-us", "suite/region-eu"),
                Set.of("suite/core", "suite/region-us", "suite/region-eu"),
                List.of(new OptionGroupSpec(
                        "GRP-REGION", "suite/deployment-region", 1, 1,
                        List.of("suite/region-us", "suite/region-eu"),
                        List.of("suite/region-us"),
                        true, true)),
                List.of(new ComponentOptionRule("RULE-EXCL-US", null, RuleKind.EXCLUDES, "suite/region-us")),
                List.of(new RepresentativeScenario("SCEN-1", OFFER, "Default region check", List.of("suite/core"))),
                "admin-proposer-1");

        SandboxPromotionVerificationResult result = service.verifyCandidate(badDefault);

        assertThat(result.promotionAllowed()).isFalse();
        assertThat(result.activeReleasePreserved()).isTrue();
        assertThat(result.failures()).anySatisfy(failure -> {
            assertThat(failure.failureCode()).isEqualTo(SandboxPromotionVerificationService.FAIL_UNSATISFIABLE_DEFAULT_MIN);
            assertThat(failure.componentPath()).isEqualTo("suite/deployment-region");
            assertThat(failure.conflictingRuleIds()).containsExactlyInAnyOrder("GRP-REGION", "RULE-EXCL-US");
        });
        assertThat(service.activeRelease(TENANT, OFFER)).contains("REL-2026.1");
    }

    @Test
    @DisplayName("A8.1: fewer defaults than minCardinality (and duplicate defaults) report exact path & group ID, block promotion, and preserve active release")
    void fewerDefaultsThanMinCardinalityBlocksPromotionAndPreservesActiveRelease() {
        CandidatePackageRelease tooFewDefaults = new CandidatePackageRelease(
                "REL-2026.2-RC2B",
                OFFER,
                TENANT,
                List.of("suite/core", "suite/node-primary", "suite/node-replica"),
                Set.of("suite/core", "suite/node-primary", "suite/node-replica"),
                List.of(new OptionGroupSpec(
                        "GRP-HA-NODES", "suite/ha-cluster/nodes", 2, 4,
                        List.of("suite/node-primary", "suite/node-replica"),
                        List.of("suite/node-primary", "suite/node-primary"),
                        true, true)),
                List.of(),
                List.of(new RepresentativeScenario("SCEN-HA", OFFER, "HA default check", List.of("suite/core"))),
                "admin-proposer-1");

        SandboxPromotionVerificationResult result = service.verifyCandidate(tooFewDefaults);

        assertThat(result.promotionAllowed()).isFalse();
        assertThat(result.activeReleasePreserved()).isTrue();
        assertThat(result.failures()).anySatisfy(failure -> {
            assertThat(failure.failureCode()).isEqualTo(SandboxPromotionVerificationService.FAIL_UNSATISFIABLE_DEFAULT_MIN);
            assertThat(failure.componentPath()).isEqualTo("suite/ha-cluster/nodes");
            assertThat(failure.conflictingRuleIds()).containsExactly("GRP-HA-NODES");
        });

        assertThatThrownBy(() -> service.approveAndPromote(new PromotionApprovalRequest(
                TENANT, OFFER, "REL-2026.2-RC2B", result.verificationId(),
                "salesvp-approver-1", Set.of(EntraRoleAuthorities.authorityFor("SalesVP")))))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo(SandboxPromotionVerificationService.ERR_PROMOTION_BLOCKED);
                });
        assertThat(service.activeRelease(TENANT, OFFER)).contains("REL-2026.1");
    }

    @Test
    @DisplayName("A8.1: default excluded by another group's default triggers UNSATISFIABLE_DEFAULT_MIN with exact path & rule IDs")
    void defaultExcludedByScopedDefaultRuleBlocksPromotion() {
        CandidatePackageRelease conflictingDefaults = new CandidatePackageRelease(
                "REL-2026.2-RC2C",
                OFFER,
                TENANT,
                List.of("suite/edition-sovereign", "suite/region-us", "suite/region-eu"),
                Set.of("suite/edition-sovereign", "suite/region-us", "suite/region-eu"),
                List.of(
                        new OptionGroupSpec(
                                "GRP-EDITION", "suite/edition", 1, 1,
                                List.of("suite/edition-sovereign"), List.of("suite/edition-sovereign"),
                                true, true),
                        new OptionGroupSpec(
                                "GRP-REGION", "suite/deployment-region", 1, 1,
                                List.of("suite/region-us", "suite/region-eu"), List.of("suite/region-us"),
                                true, true)),
                List.of(new ComponentOptionRule(
                        "RULE-SOVEREIGN-EXCL-US", "suite/edition-sovereign", RuleKind.EXCLUDES, "suite/region-us")),
                List.of(new RepresentativeScenario("SCEN-SOV", OFFER, "Sovereign default", List.of())),
                "admin-proposer-1");

        SandboxPromotionVerificationResult result = service.verifyCandidate(conflictingDefaults);

        assertThat(result.promotionAllowed()).isFalse();
        assertThat(result.activeReleasePreserved()).isTrue();
        assertThat(result.failures()).anySatisfy(failure -> {
            assertThat(failure.failureCode()).isEqualTo(SandboxPromotionVerificationService.FAIL_UNSATISFIABLE_DEFAULT_MIN);
            assertThat(failure.componentPath()).isEqualTo("suite/deployment-region");
            assertThat(failure.conflictingRuleIds()).containsExactlyInAnyOrder("GRP-REGION", "RULE-SOVEREIGN-EXCL-US");
        });
        assertThat(service.activeRelease(TENANT, OFFER)).contains("REL-2026.1");
    }

    @Test
    @DisplayName("A8.1: missing references, missing price coverage, and missing fulfillment mapping block promotion and preserve active release")
    void missingReferencesPriceCoverageAndFulfillmentMappingBlockPromotion() {
        CandidatePackageRelease incomplete = new CandidatePackageRelease(
                "REL-2026.2-RC3",
                OFFER,
                TENANT,
                List.of("suite/core", "suite/missing-sku"),
                Set.of("suite/core", "suite/region-us", "suite/addon-ai"),
                List.of(
                        new OptionGroupSpec(
                                "GRP-PRICE-GAP", "suite/addon-ai-group", 1, 1,
                                List.of("suite/addon-ai"), List.of("suite/addon-ai"),
                                false, true),
                        new OptionGroupSpec(
                                "GRP-FULFILL-GAP", "suite/deployment-region", 1, 1,
                                List.of("suite/region-us"), List.of("suite/region-us"),
                                true, false)),
                List.of(new ComponentOptionRule(
                        "RULE-REF-BROKEN", "suite/core", RuleKind.REQUIRES, "suite/ghost-target")),
                List.of(new RepresentativeScenario("SCEN-1", OFFER, "Incomplete check", List.of("suite/core"))),
                "admin-proposer-1");

        SandboxPromotionVerificationResult result = service.verifyCandidate(incomplete);

        assertThat(result.promotionAllowed()).isFalse();
        assertThat(result.activeReleasePreserved()).isTrue();
        assertThat(result.failures()).anySatisfy(failure -> {
            assertThat(failure.failureCode()).isEqualTo(SandboxPromotionVerificationService.FAIL_UNRESOLVED_REFERENCE);
            assertThat(failure.componentPath()).isEqualTo("suite/missing-sku");
        });
        assertThat(result.failures()).anySatisfy(failure -> {
            assertThat(failure.failureCode()).isEqualTo(SandboxPromotionVerificationService.FAIL_UNRESOLVED_REFERENCE);
            assertThat(failure.componentPath()).isEqualTo("suite/ghost-target");
            assertThat(failure.conflictingRuleIds()).containsExactly("RULE-REF-BROKEN");
        });
        assertThat(result.failures()).anySatisfy(failure -> {
            assertThat(failure.failureCode()).isEqualTo(SandboxPromotionVerificationService.FAIL_MISSING_PRICE_COVERAGE);
            assertThat(failure.componentPath()).isEqualTo("suite/addon-ai-group");
            assertThat(failure.conflictingRuleIds()).containsExactly("GRP-PRICE-GAP");
        });
        assertThat(result.failures()).anySatisfy(failure -> {
            assertThat(failure.failureCode()).isEqualTo(SandboxPromotionVerificationService.FAIL_MISSING_FULFILLMENT_MAPPING);
            assertThat(failure.componentPath()).isEqualTo("suite/deployment-region");
            assertThat(failure.conflictingRuleIds()).containsExactly("GRP-FULFILL-GAP");
        });
        assertThat(service.activeRelease(TENANT, OFFER)).contains("REL-2026.1");
    }

    @Test
    @DisplayName("A8.1: candidate with zero representative scenarios is blocked")
    void missingRepresentativeScenariosBlocksPromotion() {
        CandidatePackageRelease noScenarios = new CandidatePackageRelease(
                "REL-2026.2-RC4",
                OFFER,
                TENANT,
                List.of("suite/core"),
                Set.of("suite/core"),
                List.of(new OptionGroupSpec(
                        "GRP-CORE", "suite/core-group", 1, 1,
                        List.of("suite/core"), List.of("suite/core"),
                        true, true)),
                List.of(),
                List.of(),
                "admin-proposer-1");

        SandboxPromotionVerificationResult result = service.verifyCandidate(noScenarios);

        assertThat(result.promotionAllowed()).isFalse();
        assertThat(result.activeReleasePreserved()).isTrue();
        assertThat(result.failures()).anySatisfy(failure -> {
            assertThat(failure.failureCode()).isEqualTo(SandboxPromotionVerificationService.FAIL_NO_REPRESENTATIVE_SCENARIO);
            assertThat(failure.componentPath()).isEqualTo(OFFER);
        });
        assertThat(service.activeRelease(TENANT, OFFER)).contains("REL-2026.1");
    }

    @Test
    @DisplayName("A8.1: corrected candidate produces at least 1 valid configuration across multiple scenarios per offer and passes gate")
    void correctedCandidatePassesMultipleScenariosPerOffer() {
        CandidatePackageRelease corrected = validMultiScenarioCandidate("REL-2026.2", TENANT, "admin-proposer-1");

        SandboxPromotionVerificationResult verified = service.verifyCandidate(corrected);

        assertThat(verified.promotionAllowed()).isTrue();
        assertThat(verified.activeReleasePreserved()).isTrue();
        assertThat(verified.failures()).isEmpty();
        assertThat(verified.scenarioResults()).hasSize(3);
        assertThat(verified.scenarioResults()).allSatisfy(summary ->
                assertThat(summary.validConfigurationProduced()).isTrue());

        ScenarioVerificationSummary usDefault = verified.scenarioResults().get(0);
        assertThat(usDefault.scenarioId()).isEqualTo("SCEN-US-DEFAULT");
        assertThat(usDefault.resolvedSelections())
                .containsExactlyInAnyOrder("suite/core", "suite/addon-analytics", "suite/region-us");

        ScenarioVerificationSummary euExplicit = verified.scenarioResults().get(1);
        assertThat(euExplicit.scenarioId()).isEqualTo("SCEN-EU-EXPLICIT");
        assertThat(euExplicit.resolvedSelections())
                .containsExactlyInAnyOrder("suite/core", "suite/addon-analytics", "suite/region-eu");

        ScenarioVerificationSummary apacWithSecurity = verified.scenarioResults().get(2);
        assertThat(apacWithSecurity.scenarioId()).isEqualTo("SCEN-APAC-SEC");
        assertThat(apacWithSecurity.resolvedSelections())
                .containsExactlyInAnyOrder("suite/core", "suite/addon-analytics", "suite/region-apac", "suite/addon-security");

        // Verification alone MUST NOT activate candidate release before independent approval
        assertThat(service.activeRelease(TENANT, OFFER)).contains("REL-2026.1");
    }

    @Test
    @DisplayName("A8.1: independent reviewer separation refuses self-approval (403), missing approver role (403), and cross-tenant verification IDs (404)")
    void independentReviewerSeparationRoleGateAndTenantIsolation() {
        SandboxPromotionVerificationResult verified = service.verifyCandidate(
                validMultiScenarioCandidate("REL-2026.2", TENANT, "admin-proposer-1"));

        // Self-approval (including case-insensitive match) MUST fail closed 403 SELF_APPROVAL_FORBIDDEN
        assertThatThrownBy(() -> service.approveAndPromote(new PromotionApprovalRequest(
                TENANT, OFFER, "REL-2026.2", verified.verificationId(),
                "Admin-Proposer-1", Set.of(EntraRoleAuthorities.authorityFor("DealDesk")))))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(ex.getErrorCode()).isEqualTo(SandboxPromotionVerificationService.ERR_SELF_APPROVAL_FORBIDDEN);
                });

        // Approver without DealDesk/SalesVP/CFO authority MUST fail closed 403 APPROVER_ROLE_REQUIRED
        assertThatThrownBy(() -> service.approveAndPromote(new PromotionApprovalRequest(
                TENANT, OFFER, "REL-2026.2", verified.verificationId(),
                "other-admin-2", Set.of(EntraRoleAuthorities.authorityFor("Admin")))))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(ex.getErrorCode()).isEqualTo(SandboxPromotionVerificationService.ERR_APPROVER_ROLE_REQUIRED);
                });

        // Cross-tenant use of verificationId MUST fail closed 404 ResourceNotFoundException
        assertThatThrownBy(() -> service.approveAndPromote(new PromotionApprovalRequest(
                OTHER_TENANT, OFFER, "REL-2026.2", verified.verificationId(),
                "cfo-other-tenant", Set.of(EntraRoleAuthorities.authorityFor("CFO")))))
                .isInstanceOf(ResourceNotFoundException.class);

        // Neither tenant's active release was mutated by rejected attempts
        assertThat(service.activeRelease(TENANT, OFFER)).contains("REL-2026.1");
        assertThat(service.activeRelease(OTHER_TENANT, OFFER)).contains("REL-OTHER-1.0");
    }

    @ParameterizedTest
    @ValueSource(strings = {"DealDesk", "SalesVP", "CFO"})
    @DisplayName("A8.1: independent reviewer holding DealDesk, SalesVP, or CFO promotes passing candidate release")
    void authorizedIndependentRolesCanPromote(String roleName) {
        SandboxPromotionVerificationResult verified = service.verifyCandidate(
                validMultiScenarioCandidate("REL-2026.2-" + roleName, TENANT, "admin-proposer-1"));

        PromotionDecisionRecord promoted = service.approveAndPromote(new PromotionApprovalRequest(
                TENANT, OFFER, "REL-2026.2-" + roleName, verified.verificationId(),
                "reviewer-" + roleName.toLowerCase(), Set.of(EntraRoleAuthorities.authorityFor(roleName))));

        assertThat(promoted.promotedReleaseId()).isEqualTo("REL-2026.2-" + roleName);
        assertThat(promoted.previousActiveReleaseId()).isEqualTo("REL-2026.1");
        assertThat(promoted.proposedBy()).isEqualTo("admin-proposer-1");
        assertThat(promoted.approvedBy()).isEqualTo("reviewer-" + roleName.toLowerCase());
        assertThat(promoted.promotedAt()).isEqualTo(NOW);
        assertThat(service.activeRelease(TENANT, OFFER)).contains("REL-2026.2-" + roleName);
    }

    @ParameterizedTest
    @ValueSource(strings = {"system", "SYSTEM", "  system  ", "   "})
    @DisplayName("A8.1: generic 'system' or blank actor is rejected 403 ACTOR_REQUIRED on both verify and approve")
    void genericSystemOrBlankActorIsRejected(String forbiddenActor) {
        CandidatePackageRelease badProposer = validMultiScenarioCandidate("REL-2026.2-SYS", TENANT, forbiddenActor);
        assertThatThrownBy(() -> service.verifyCandidate(badProposer))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(ex.getErrorCode()).isEqualTo(SandboxPromotionVerificationService.ERR_ACTOR_REQUIRED);
                });

        SandboxPromotionVerificationResult verified = service.verifyCandidate(
                validMultiScenarioCandidate("REL-2026.2-OK", TENANT, "admin-proposer-1"));
        assertThatThrownBy(() -> service.approveAndPromote(new PromotionApprovalRequest(
                TENANT, OFFER, "REL-2026.2-OK", verified.verificationId(),
                forbiddenActor, Set.of(EntraRoleAuthorities.authorityFor("CFO")))))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(ex.getErrorCode()).isEqualTo(SandboxPromotionVerificationService.ERR_ACTOR_REQUIRED);
                });
        assertThat(service.activeRelease(TENANT, OFFER)).contains("REL-2026.1");
    }

    private static CandidatePackageRelease validMultiScenarioCandidate(
            String releaseId,
            String tenantId,
            String proposedBy) {
        return new CandidatePackageRelease(
                releaseId,
                OFFER,
                tenantId,
                List.of("suite/core", "suite/addon-analytics", "suite/region-us", "suite/region-eu",
                        "suite/region-apac", "suite/addon-security"),
                Set.of("suite/core", "suite/addon-analytics", "suite/region-us", "suite/region-eu",
                        "suite/region-apac", "suite/addon-security"),
                List.of(new OptionGroupSpec(
                        "GRP-REGION", "suite/deployment-region", 1, 1,
                        List.of("suite/region-us", "suite/region-eu", "suite/region-apac"),
                        List.of("suite/region-us"),
                        true, true)),
                List.of(new ComponentOptionRule(
                        "RULE-REQ-101", "suite/core", RuleKind.REQUIRES, "suite/addon-analytics")),
                List.of(
                        new RepresentativeScenario("SCEN-US-DEFAULT", OFFER, "Enterprise US default",
                                List.of("suite/core")),
                        new RepresentativeScenario("SCEN-EU-EXPLICIT", OFFER, "Enterprise EU explicit",
                                List.of("suite/core", "suite/region-eu")),
                        new RepresentativeScenario("SCEN-APAC-SEC", OFFER, "Enterprise APAC with security add-on",
                                List.of("suite/core", "suite/region-apac", "suite/addon-security"))),
                proposedBy);
    }
}
