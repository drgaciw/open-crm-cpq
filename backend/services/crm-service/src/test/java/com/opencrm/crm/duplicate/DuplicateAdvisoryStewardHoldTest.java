package com.opencrm.crm.duplicate;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.crm.contact.Contact;
import com.opencrm.crm.contact.ContactRepository;
import com.opencrm.crm.contact.ContactStatus;
import com.opencrm.crm.duplicate.DuplicateStewardDecision.DuplicateStewardStatus;
import com.opencrm.crm.organization.Organization;
import com.opencrm.crm.organization.OrganizationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-517 A4.2: Minimized PII-free duplicate pair features, steward conflict hold, and zero auto-merge")
class DuplicateAdvisoryStewardHoldTest {

    private OrganizationRepository organizationRepository;
    private ContactRepository contactRepository;
    private DuplicateCandidateAccess access;
    private DuplicateCandidateService service;

    @BeforeEach
    void setUp() {
        organizationRepository = mock(OrganizationRepository.class);
        contactRepository = mock(ContactRepository.class);
        access = mock(DuplicateCandidateAccess.class);
        service = new DuplicateCandidateService(organizationRepository, contactRepository, access);
    }

    @Test
    @DisplayName("A4.2: minimized organization & contact pair features expose opaque refs and hashed tokens with ZERO raw PII")
    void minimizedPairFeaturesStripAllRawEmailsPhonesAndContactIdentifiers() throws Exception {
        Organization orgA = Organization.builder()
                .name("Acme Industrial")
                .websiteDomain("acme.example")
                .phone("+1-555-010-9988")
                .ownerId("owner-alice")
                .build();
        orgA.setId(10L);

        Organization orgB = Organization.builder()
                .name("Acme Industrial Corp")
                .website("https://www.acme.example/about")
                .phone("+1 555 010 9988")
                .ownerId("owner-bob")
                .build();
        orgB.setId(20L);

        MinimizedDuplicatePairFeatures orgFeatures = service.buildMinimizedOrganizationPairFeatures(orgA, orgB, true);
        assertThat(orgFeatures.sourceEntityRef()).isEqualTo("org:10");
        assertThat(orgFeatures.candidateEntityRef()).isEqualTo("org:20");
        assertThat(orgFeatures.pairType()).isEqualTo(DuplicateCandidateType.ORGANIZATION);
        assertThat(orgFeatures.hashedDomainToken()).startsWith("dom:");
        assertThat(orgFeatures.exactNormalizedPhoneMatch()).isTrue();
        assertThat(orgFeatures.ownershipVerifiedConflict()).isTrue();
        assertThat(orgFeatures.humanEnteredDataConflict()).isTrue();
        assertThat(orgFeatures.matchReasons()).contains(DuplicateMatchReason.DOMAIN);

        String orgJson = new ObjectMapper().writeValueAsString(orgFeatures);
        assertThat(orgJson).doesNotContain("Acme Industrial", "acme.example", "555-010-9988", "555 010 9988", "owner-alice", "owner-bob");

        Contact contactA = Contact.builder()
                .firstName("Ada")
                .lastName("Lovelace")
                .email("ada.lovelace@acme.example")
                .phone("+44-20-7946-0192")
                .status(ContactStatus.ACTIVE)
                .organization(orgA)
                .ownerId("owner-alice")
                .build();
        contactA.setId(101L);

        Contact contactB = Contact.builder()
                .firstName("Ada")
                .lastName("Lovelace")
                .email("ADA.LOVELACE@acme.example")
                .phone("+44 20 7946 0192")
                .status(ContactStatus.ACTIVE)
                .organization(orgA)
                .ownerId("owner-alice")
                .build();
        contactB.setId(202L);

        MinimizedDuplicatePairFeatures contactFeatures = service.buildMinimizedContactPairFeatures(contactA, contactB, false, false);
        assertThat(contactFeatures.sourceEntityRef()).isEqualTo("contact:101");
        assertThat(contactFeatures.candidateEntityRef()).isEqualTo("contact:202");
        assertThat(contactFeatures.pairType()).isEqualTo(DuplicateCandidateType.CONTACT);
        assertThat(contactFeatures.hashedEmailDomainToken()).startsWith("edom:");
        assertThat(contactFeatures.exactNormalizedEmailMatch()).isTrue();
        assertThat(contactFeatures.exactNormalizedPhoneMatch()).isTrue();
        assertThat(contactFeatures.matchReasons()).contains(DuplicateMatchReason.EMAIL);

        String contactJson = new ObjectMapper().writeValueAsString(contactFeatures);
        assertThat(contactJson).doesNotContain(
                "ada.lovelace@acme.example", "ADA.LOVELACE@acme.example", "acme.example",
                "Ada", "Lovelace", "7946", "0192", "owner-alice");

        verifyNoInteractions(organizationRepository, contactRepository);
    }

    @Test
    @DisplayName("A4.2: 0.99 same-entity signal conflicting with verified ownership or human data is held in STEWARD_CONFLICT_HOLD with zero auto-merge and no band promotion")
    void holds099SignalOnOwnershipOrHumanConflictWithoutAutoMergeOrBandPromotion() {
        // 1. 0.99 signal conflicting with verified ownership -> STEWARD_CONFLICT_HOLD (CONFLICTS_WITH_VERIFIED_OWNERSHIP)
        AdvisoryDuplicateSignal ownershipConflict = new AdvisoryDuplicateSignal(
                "org:10", "org:20", DuplicateCandidateType.ORGANIZATION,
                new BigDecimal("0.99"), "POSSIBLE",
                true, false, "jev-1.13", "corr-own-1");

        DuplicateStewardDecision ownershipDecision = service.evaluateAdvisoryDuplicateSignal(ownershipConflict);
        assertThat(ownershipDecision.status()).isEqualTo(DuplicateStewardStatus.STEWARD_CONFLICT_HOLD);
        assertThat(ownershipDecision.holdReason()).isEqualTo(DuplicateStewardDecision.REASON_CONFLICTS_WITH_VERIFIED_OWNERSHIP);
        assertThat(ownershipDecision.effectiveVerificationBand()).isEqualTo("POSSIBLE");
        assertThat(ownershipDecision.auditOnlyModelConfidence()).isEqualByComparingTo("0.99");
        assertThat(ownershipDecision.autoMergeAuthorized()).isFalse();
        assertThat(ownershipDecision.accountMutated()).isFalse();
        assertThat(ownershipDecision.requiredWorkflow()).contains("BC-12-04");

        // 2. 0.99 signal conflicting with human-entered data -> STEWARD_CONFLICT_HOLD (CONFLICTS_WITH_HUMAN_DATA)
        AdvisoryDuplicateSignal humanConflict = new AdvisoryDuplicateSignal(
                "org:10", "org:20", DuplicateCandidateType.ORGANIZATION,
                new BigDecimal("0.99"), "PROBABLE",
                false, true, "jev-1.13", "corr-hum-1");

        DuplicateStewardDecision humanDecision = service.evaluateAdvisoryDuplicateSignal(humanConflict);
        assertThat(humanDecision.status()).isEqualTo(DuplicateStewardStatus.STEWARD_CONFLICT_HOLD);
        assertThat(humanDecision.holdReason()).isEqualTo(DuplicateStewardDecision.REASON_CONFLICTS_WITH_HUMAN_DATA);
        assertThat(humanDecision.effectiveVerificationBand()).isEqualTo("PROBABLE");
        assertThat(humanDecision.autoMergeAuthorized()).isFalse();
        assertThat(humanDecision.accountMutated()).isFalse();

        // 3. Even non-conflicting 0.99 signal NEVER auto-merges and NEVER raises verification band
        AdvisoryDuplicateSignal cleanSignal = new AdvisoryDuplicateSignal(
                "org:10", "org:20", DuplicateCandidateType.ORGANIZATION,
                new BigDecimal("0.99"), "POSSIBLE",
                false, false, "jev-1.13", "corr-clean-1");

        DuplicateStewardDecision cleanDecision = service.evaluateAdvisoryDuplicateSignal(cleanSignal);
        assertThat(cleanDecision.status()).isEqualTo(DuplicateStewardStatus.STEWARD_REVIEW_SUGGESTED);
        assertThat(cleanDecision.holdReason()).isNull();
        assertThat(cleanDecision.effectiveVerificationBand()).isEqualTo("POSSIBLE");
        assertThat(cleanDecision.autoMergeAuthorized()).isFalse();
        assertThat(cleanDecision.accountMutated()).isFalse();

        verifyNoInteractions(organizationRepository, contactRepository);
    }
}
