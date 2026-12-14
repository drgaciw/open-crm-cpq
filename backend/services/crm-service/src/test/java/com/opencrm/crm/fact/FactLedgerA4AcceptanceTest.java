package com.opencrm.crm.fact;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.crm.config.GlobalExceptionHandler;
import com.opencrm.crm.fields.FixtureTenants;
import com.opencrm.security.Caller;
import com.opencrm.security.CurrentActor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-512 (BC-12-12, Dec 11 Approved A4.1 & A4.2 + Proposals Inbox) end-to-end acceptance suite.
 */
@Tag("unit")
@ExtendWith(MockitoExtension.class)
@DisplayName("DRG-512 A4.1/A4.2 & Proposals Inbox: Provenance Dedup, Steward Hold, +1 Sensitive Band, PII-Free Model Projection & Audited Decisions")
class FactLedgerA4AcceptanceTest {

    private static final Instant NOW = Instant.parse("2026-12-12T18:00:00Z");
    private static final String TENANT_A = FixtureTenants.A;

    @Mock
    private CrmFactRepository factRepository;
    @Mock
    private RecordFieldAccess recordFields;
    @Mock
    private FactDecisionAudit decisionAudit;
    @Mock
    private CurrentActor currentActor;

    private FactLedgerService service;

    @BeforeEach
    void setUp() {
        service = new FactLedgerService(
                factRepository,
                recordFields,
                new Adr028EvidenceWeights(),
                decisionAudit,
                currentActor,
                Clock.fixed(NOW, ZoneOffset.UTC));
        signIn(TENANT_A);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("A4.1: repeated primary provenance (0.70 + 0.70 = 0.70) then independent source (+ 0.60 = 0.88), plus originSource/provenanceId & canonical URL dedup")
    void a41ProvenanceDeduplicationExactMathAndOriginSourceAliases() {
        // Two sites repeating one primary observation (weight 0.70 each) MUST stay 0.7000 (NOT 0.9100)
        BigDecimal repeated = FactScoreCalculator.scoreByProvenance(List.of(
                new FactScoreCalculator.ProvenanceObservation(null, "sec-10k-2026-acme", null,
                        "https://mirror-a.example/filing?utm_source=feed", new BigDecimal("0.70")),
                new FactScoreCalculator.ProvenanceObservation(null, "SEC-10K-2026-ACME", null,
                        "https://mirror-b.example/reprint#summary", new BigDecimal("0.70"))
        ));
        assertThat(repeated).isEqualByComparingTo("0.7000");

        // Adding a third independent source (weight 0.60) -> 1 - (1 - 0.70)*(1 - 0.60) = 0.8800
        BigDecimal withIndependent = FactScoreCalculator.scoreByProvenance(List.of(
                new FactScoreCalculator.ProvenanceObservation(null, "sec-10k-2026-acme", null,
                        "https://mirror-a.example/filing", new BigDecimal("0.70")),
                new FactScoreCalculator.ProvenanceObservation(null, null, "sec-10k-2026-acme",
                        "https://mirror-b.example/reprint", new BigDecimal("0.70")),
                new FactScoreCalculator.ProvenanceObservation("reuters-wire-2026-09", null, null,
                        "https://reuters.example/acme-deal", new BigDecimal("0.60"))
        ));
        assertThat(withIndependent).isEqualByComparingTo("0.8800");

        // Tracking query params & fragments on the same URL collapse to one canonical provenance key
        String keyA = FactScoreCalculator.canonicalObservationKey(null, "https://acme.example/team/?utm_source=google&ref=home#exec");
        String keyB = FactScoreCalculator.canonicalObservationKey(null, "https://ACME.EXAMPLE/team");
        assertThat(keyA).isEqualTo(keyB);

        // End-to-end propose using originSource & provenanceId fields on EvidenceRequest
        agent();
        when(factRepository.findCurrent(anyString(), any(), anyString(), anyString())).thenReturn(List.of());
        when(recordFields.read(any(), anyLong(), anyString(), anyString())).thenReturn(Optional.empty());
        when(factRepository.save(any(CrmFact.class))).thenAnswer(inv -> inv.getArgument(0));

        EvidenceRequest ev1 = new EvidenceRequest();
        ev1.setKind(EvidenceKind.SIGNATURE_BLOCK); // 0.80
        ev1.setOriginSource("filing:acme-2026");
        ev1.setUrl("https://site-a.example/p1");

        EvidenceRequest ev2 = new EvidenceRequest();
        ev2.setKind(EvidenceKind.SIGNATURE_BLOCK); // 0.80 same provenance -> stays 0.8000 PROBABLE (NOT 0.9600!)
        ev2.setProvenanceId("FILING:ACME-2026");
        ev2.setUrl("https://site-b.example/p2");

        ProposeFactRequest req = new ProposeFactRequest();
        req.setFieldKey("industry");
        req.setValue("Industrial Automation");
        req.setMethod("ai-enrichment");
        req.setEvidence(List.of(ev1, ev2));

        FactResponse resp = service.propose(FactSubjectType.ORGANIZATION, 12L, TENANT_A, req);
        assertThat(resp.getScore()).isEqualByComparingTo("0.8000");
        assertThat(resp.getBand()).isEqualTo(FactBand.PROBABLE);
        assertThat(resp.getStatus()).isEqualTo(FactStatus.PROPOSED);
        assertThat(resp.isAppliedToRecord()).isFalse();
    }

    @Test
    @DisplayName("A4.2: sensitive fields (email, organizationId, accountId, ownerId) enforce +1 band and human-set values are never overwritten")
    void a42SensitiveFieldsRequireElevatedBandAndHumanValuesNeverOverwritten() {
        assertThat(StandardFactFields.sensitive("email")).isTrue();
        assertThat(StandardFactFields.sensitive("organizationId")).isTrue();
        assertThat(StandardFactFields.sensitive("parentOrganizationId")).isTrue();
        assertThat(StandardFactFields.sensitive("accountId")).isTrue();
        assertThat(StandardFactFields.sensitive("account_id")).isTrue();
        assertThat(StandardFactFields.sensitive("ownerId")).isTrue();
        assertThat(StandardFactFields.sensitive("owner_id")).isTrue();
        assertThat(StandardFactFields.sensitive("jobTitle")).isFalse();

        // Even with 0.99 primary score from an agent, sensitive ownerId demotes VERIFIED -> PROBABLE (PROPOSED, never auto-applied!)
        agent();
        when(factRepository.findCurrent(anyString(), any(), anyString(), anyString())).thenReturn(List.of());
        when(recordFields.read(any(), anyLong(), anyString(), anyString())).thenReturn(Optional.empty());
        when(factRepository.save(any(CrmFact.class))).thenAnswer(inv -> inv.getArgument(0));

        EvidenceRequest ev1 = new EvidenceRequest();
        ev1.setKind(EvidenceKind.EXACT_EMAIL_MATCH);
        ev1.setPrimaryObservationKey("k1");
        EvidenceRequest ev2 = new EvidenceRequest();
        ev2.setKind(EvidenceKind.SYNCED_THREAD_REPLY);
        ev2.setPrimaryObservationKey("k2");

        ProposeFactRequest ownerReq = new ProposeFactRequest();
        ownerReq.setFieldKey("ownerId");
        ownerReq.setValue("rep-99");
        ownerReq.setMethod("ai-enrichment");
        ownerReq.setEvidence(List.of(ev1, ev2));

        FactResponse ownerResp = service.propose(FactSubjectType.ORGANIZATION, 5L, TENANT_A, ownerReq);
        assertThat(ownerResp.getScore()).isEqualByComparingTo("0.9900");
        assertThat(ownerResp.isSensitive()).isTrue();
        assertThat(ownerResp.getBand()).isEqualTo(FactBand.PROBABLE);
        assertThat(ownerResp.getStatus()).isEqualTo(FactStatus.PROPOSED);
        assertThat(ownerResp.isAppliedToRecord()).isFalse();
        verify(recordFields, never()).write(any(), anyLong(), anyString(), anyString(), anyString());

        // Human-set non-sensitive value is also NEVER overwritten by a 0.99 agent signal
        when(recordFields.read(FactSubjectType.CONTACT, 4L, "jobTitle", TENANT_A))
                .thenReturn(Optional.of(new ColumnState("Chief Architect", "human-oid-7")));
        ProposeFactRequest titleReq = new ProposeFactRequest();
        titleReq.setFieldKey("jobTitle");
        titleReq.setValue("VP Engineering");
        titleReq.setMethod("ai-enrichment");
        titleReq.setEvidence(List.of(ev1, ev2));

        FactResponse titleResp = service.propose(FactSubjectType.CONTACT, 4L, TENANT_A, titleReq);
        assertThat(titleResp.getStatus()).isEqualTo(FactStatus.PROPOSED);
        assertThat(titleResp.isHumanProtected()).isTrue();
        assertThat(titleResp.isAppliedToRecord()).isFalse();
        verify(recordFields, never()).write(any(), anyLong(), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("A4.2: ModelSafeFactProjection strips raw contact emails/phones/names and FactController rejects client modelConfidence")
    void a42ModelSafeProjectionStripsRawContactPiiAndRejectsClientConfidence() throws Exception {
        FactResponse rawContactEmail = FactResponse.builder()
                .id(77L)
                .stored(true)
                .tenantId(TENANT_A)
                .subjectType(FactSubjectType.CONTACT)
                .subjectId("42")
                .fieldKey("email")
                .value("ada.lovelace@acme.example")
                .score(new BigDecimal("0.9900"))
                .band(FactBand.VERIFIED)
                .status(FactStatus.UNRESOLVED)
                .sensitive(true)
                .contradicting(true)
                .stewardHold(true)
                .observedAt(NOW)
                .evidence(List.of(FactEvidenceResponse.builder()
                        .kind(EvidenceKind.EXACT_EMAIL_MATCH)
                        .weight(new BigDecimal("0.95"))
                        .assertedValue("ada.lovelace@acme.example")
                        .build()))
                .build();

        ModelSafeFactProjection projection = ModelSafeFactProjection.from(rawContactEmail);
        assertThat(projection.subjectRef()).isEqualTo("contact:42");
        assertThat(projection.opaqueValueDigest()).startsWith("val:");
        assertThat(projection.stewardHold()).isTrue();
        assertThat(projection.evidenceCount()).isEqualTo(1);

        String json = new ObjectMapper().registerModule(new JavaTimeModule()).writeValueAsString(projection);
        assertThat(json).doesNotContain("ada.lovelace@acme.example", "acme.example");
        ModelSafeFactProjection.requireNoRawContactIdentifiers(json);

        assertThatThrownBy(() -> ModelSafeFactProjection.requireNoRawContactIdentifiers(
                "{\"contact\":\"ada.lovelace@acme.example\"}"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("raw contact identifier");
        assertThatThrownBy(() -> ModelSafeFactProjection.requireNoRawContactIdentifiers(
                "{\"phone\":\"+1-555-867-5309\"}"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("raw contact identifier");

        // FactController rejects client-supplied modelConfidence with HTTP 400 FACT_SCORE_NOT_CLIENT_SUPPLIED
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new FactController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setValidator(validator)
                .build();
        mvc.perform(post("/api/v1/contacts/42/facts")
                        .param("tenant", TENANT_A)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fieldKey":"jobTitle","value":"VP Sales","method":"enrichment","modelConfidence":0.99,
                                 "evidence":[{"kind":"CITED_WEB_ANSWER"}]}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("FACT_SCORE_NOT_CLIENT_SUPPLIED"));
    }

    @Test
    @DisplayName("Proposals Inbox: tenant-wide listing/filtering (omitting PROVENANCE) and audited human accept/dismiss with BC-20-01 entry")
    void tenantWideProposalsInboxFilteringAndAuditedAcceptDismiss() {
        CrmFact contactProposal = storedFact(101L, TENANT_A, FactSubjectType.CONTACT, "42",
                "jobTitle", "CTO", FactStatus.PROPOSED, NOW.minusSeconds(60));
        CrmFact orgHold = storedFact(102L, TENANT_A, FactSubjectType.ORGANIZATION, "9",
                "ownerId", "rep-99", FactStatus.UNRESOLVED, NOW);

        when(factRepository.findTenantInbox(TENANT_A, FactStatus.inbox()))
                .thenReturn(List.of(contactProposal, orgHold));
        when(factRepository.findTenantInboxBySubjectType(TENANT_A, FactSubjectType.ORGANIZATION, List.of(FactStatus.UNRESOLVED)))
                .thenReturn(List.of(orgHold));

        // 1. Tenant-wide inbox lists PROPOSED and UNRESOLVED newest-observed first
        List<FactResponse> allInbox = service.listTenantProposals(TENANT_A, null, null);
        assertThat(allInbox).extracting(FactResponse::getId, FactResponse::getStatus, FactResponse::isStewardHold)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(102L, FactStatus.UNRESOLVED, true),
                        org.assertj.core.groups.Tuple.tuple(101L, FactStatus.PROPOSED, false));

        // 2. Filtered by subjectType=ORGANIZATION and status=UNRESOLVED
        List<FactResponse> holdsOnly = service.listTenantProposals(TENANT_A, FactSubjectType.ORGANIZATION, FactStatus.UNRESOLVED);
        assertThat(holdsOnly).singleElement().extracting(FactResponse::getId).isEqualTo(102L);

        // 3. Refuses non-inbox status filter (PROVENANCE never surfaced in inbox) and blank tenant
        assertThatThrownBy(() -> service.listTenantProposals(TENANT_A, null, FactStatus.PROVENANCE))
                .isInstanceOfSatisfying(BusinessException.class, ex ->
                        assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));
        assertThatThrownBy(() -> service.listTenantProposals("  ", null, null))
                .isInstanceOfSatisfying(BusinessException.class, ex ->
                        assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));

        // 4. Human accepts contactProposal -> writes record, stamps decidedBy/decidedAt, emits FactAuditEntry
        human("steward-oid-1");
        when(factRepository.findActiveById(101L)).thenReturn(Optional.of(contactProposal));
        when(factRepository.findCurrent(TENANT_A, FactSubjectType.CONTACT, "42", "jobTitle"))
                .thenReturn(List.of(contactProposal));
        when(recordFields.write(FactSubjectType.CONTACT, 42L, "jobTitle", "CTO", TENANT_A)).thenReturn(true);
        when(factRepository.save(any(CrmFact.class))).thenAnswer(inv -> inv.getArgument(0));

        FactResponse accepted = service.accept(FactSubjectType.CONTACT, 42L, 101L, TENANT_A);
        assertThat(accepted.getStatus()).isEqualTo(FactStatus.APPLIED);
        assertThat(accepted.getDecidedBy()).isEqualTo("steward-oid-1");
        assertThat(accepted.getDecidedAt()).isEqualTo(NOW);
        assertThat(accepted.isAppliedToRecord()).isTrue();

        ArgumentCaptor<FactAuditEntry> auditCaptor = ArgumentCaptor.forClass(FactAuditEntry.class);
        verify(decisionAudit).record(auditCaptor.capture());
        assertThat(auditCaptor.getValue().tenantId()).isEqualTo(TENANT_A);
        assertThat(auditCaptor.getValue().factId()).isEqualTo(101L);
        assertThat(auditCaptor.getValue().action()).isEqualTo(FactStatus.APPLIED);
        assertThat(auditCaptor.getValue().actorId()).isEqualTo("steward-oid-1");
        assertThat(auditCaptor.getValue().at()).isEqualTo(NOW);

        // 5. Human dismisses orgHold -> does NOT write record, marks DISMISSED, emits FactAuditEntry
        when(factRepository.findActiveById(102L)).thenReturn(Optional.of(orgHold));
        FactResponse dismissed = service.dismiss(FactSubjectType.ORGANIZATION, 9L, 102L, TENANT_A);
        assertThat(dismissed.getStatus()).isEqualTo(FactStatus.DISMISSED);
        assertThat(dismissed.getDecidedBy()).isEqualTo("steward-oid-1");
        assertThat(dismissed.getDecidedAt()).isEqualTo(NOW);
        assertThat(dismissed.isAppliedToRecord()).isFalse();
    }

    private void agent() {
        when(currentActor.caller()).thenReturn(Optional.of(new Caller.Service("enrichment-agent", Set.of())));
        when(currentActor.id()).thenReturn("service:enrichment-agent");
    }

    private void human(String oid) {
        when(currentActor.caller()).thenReturn(Optional.of(new Caller.User(oid, Set.of())));
        when(currentActor.id()).thenReturn(oid);
    }

    private static CrmFact storedFact(
            Long id, String tenantId, FactSubjectType subjectType, String subjectId,
            String fieldKey, String value, FactStatus status, Instant observedAt) {
        CrmFact fact = new CrmFact();
        fact.setId(id);
        fact.setTenantId(tenantId);
        fact.setSubjectType(subjectType);
        fact.setSubjectId(subjectId);
        fact.setFieldKey(fieldKey);
        fact.setFactValue(value);
        fact.setScore(new BigDecimal("0.8800"));
        fact.setBand(FactBand.PROBABLE);
        fact.setStatus(status);
        fact.setMethod("ai-enrichment");
        fact.setWeightCatalogVersion(Adr028EvidenceWeights.VERSION);
        fact.setWriterKind(WriterKind.AGENT);
        fact.setObservedAt(observedAt);
        return fact;
    }

    private static void signIn(String tid) {
        Jwt jwt = Jwt.withTokenValue("test")
                .header("alg", "none")
                .subject("steward-oid-1")
                .claim("oid", "steward-oid-1")
                .claim("scp", "user")
                .claim("tid", tid)
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
    }
}
