package com.opencrm.ai.enrichment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.opencrm.ai.enrichment.EnrichmentFactLedgerClient.FactWriteOutcome;
import com.opencrm.ai.enrichment.EnrichmentModels.FactEvidenceBody;
import com.opencrm.ai.enrichment.EnrichmentModels.FactProposalBody;
import com.opencrm.ai.enrichment.EnrichmentModels.SubjectType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@Tag("unit")
@DisplayName("DRG-513 AC-3: EnrichmentFactLedgerClient writes ONLY to crm-service ADR-028 fact ledger")
class EnrichmentFactLedgerClientTest {

    private MockRestServiceServer server;
    private EnrichmentFactLedgerClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://gateway.local");
        server = MockRestServiceServer.bindTo(builder).build();
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        client = new EnrichmentFactLedgerClient(builder.build(), mapper);
    }

    @Test
    void proposesContactFactViaPostContactsFactsWithZeroClientScoreOrWeight() {
        server.expect(requestTo("http://gateway.local/api/v1/contacts/42/facts"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.fieldKey").value("title"))
                .andExpect(jsonPath("$.value").value("VP of Engineering"))
                .andExpect(jsonPath("$.method").value("ai-enrichment"))
                .andExpect(jsonPath("$.evidence[0].kind").value("CITED_WEB_ANSWER"))
                .andExpect(jsonPath("$.evidence[0].url").value("https://acme.example/team"))
                .andExpect(jsonPath("$.score").doesNotExist())
                .andExpect(jsonPath("$.weight").doesNotExist())
                .andExpect(jsonPath("$.evidence[0].weight").doesNotExist())
                .andRespond(withSuccess(
                        "{\"success\":true,\"data\":{\"stored\":true,\"status\":\"PROPOSED\",\"band\":\"POSSIBLE\"}}",
                        MediaType.APPLICATION_JSON));

        FactProposalBody body = new FactProposalBody(
                "title",
                "VP of Engineering",
                EnrichmentModels.ENRICHMENT_METHOD,
                List.of(new FactEvidenceBody("CITED_WEB_ANSWER", "https://acme.example/team",
                        Instant.parse("2026-12-09T18:00:00Z"), "VP of Engineering")));

        FactWriteOutcome outcome = client.proposeFact(SubjectType.CONTACT, 42L, body);
        assertThat(outcome.accepted()).isTrue();
        assertThat(outcome.stored()).isTrue();
        assertThat(outcome.status()).isEqualTo("PROPOSED");
        assertThat(outcome.band()).isEqualTo("POSSIBLE");
        server.verify();
    }

    @Test
    void proposesOrganizationFactViaPostOrganizationsFacts() {
        server.expect(requestTo("http://gateway.local/api/v1/organizations/99/facts"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.fieldKey").value("industry"))
                .andExpect(jsonPath("$.value").value("Industrial Automation"))
                .andExpect(jsonPath("$.evidence[0].kind").value("CITED_WEB_ANSWER"))
                .andRespond(withSuccess(
                        "{\"success\":true,\"data\":{\"stored\":true,\"status\":\"PROPOSED\",\"band\":\"PROBABLE\"}}",
                        MediaType.APPLICATION_JSON));

        FactProposalBody body = new FactProposalBody(
                "industry",
                "Industrial Automation",
                EnrichmentModels.ENRICHMENT_METHOD,
                List.of(new FactEvidenceBody("CITED_WEB_ANSWER", "https://acme.example/about",
                        Instant.parse("2026-12-09T18:00:00Z"), "Industrial Automation")));

        FactWriteOutcome outcome = client.proposeFact(SubjectType.ORGANIZATION, 99L, body);
        assertThat(outcome.accepted()).isTrue();
        assertThat(outcome.band()).isEqualTo("PROBABLE");
        server.verify();
    }

    @Test
    void rejectsUnsupportedEvidenceKindBeforeHttpCall() {
        FactProposalBody bad = new FactProposalBody(
                "title",
                "CTO",
                EnrichmentModels.ENRICHMENT_METHOD,
                List.of(new FactEvidenceBody("MODEL_GUESS", "https://acme.example", Instant.now(), "CTO")));

        assertThatThrownBy(() -> client.proposeFact(SubjectType.CONTACT, 42L, bad))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unsupported ADR-028 evidence kind");
    }

    @Test
    void classifies409IdentitySuppressedAsTerminalNonRetryableRejection() {
        server.expect(requestTo("http://gateway.local/api/v1/contacts/42/facts"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.CONFLICT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"success\":false,\"errorCode\":\"IDENTITY_SUPPRESSED\",\"message\":\"Suppressed\"}"));

        FactProposalBody body = new FactProposalBody(
                "title", "VP Sales", EnrichmentModels.ENRICHMENT_METHOD,
                List.of(new FactEvidenceBody("CITED_WEB_ANSWER", "https://acme.example/team",
                        Instant.parse("2026-12-09T18:00:00Z"), "VP Sales")));

        FactWriteOutcome outcome = client.proposeFact(SubjectType.CONTACT, 42L, body);
        assertThat(outcome.accepted()).isFalse();
        assertThat(outcome.retryable()).isFalse();
        assertThat(outcome.httpStatus()).isEqualTo(409);
        server.verify();
    }

    @Test
    void classifies503And429AsTransientRetryableFailures() {
        server.expect(requestTo("http://gateway.local/api/v1/organizations/99/facts"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        FactProposalBody body = new FactProposalBody(
                "industry", "SaaS", EnrichmentModels.ENRICHMENT_METHOD,
                List.of(new FactEvidenceBody("CITED_WEB_ANSWER", "https://acme.example/about",
                        Instant.parse("2026-12-09T18:00:00Z"), "SaaS")));

        FactWriteOutcome outcome = client.proposeFact(SubjectType.ORGANIZATION, 99L, body);
        assertThat(outcome.accepted()).isFalse();
        assertThat(outcome.retryable()).isTrue();
        assertThat(outcome.httpStatus()).isEqualTo(503);
        server.verify();
    }

    @Test
    void forwardsPrimaryObservationKeyAndNeverSendsModelConfidenceToFactLedger() {
        String obsKey = "obs:0123456789abcdef0123456789abcdef";
        server.expect(requestTo("http://gateway.local/api/v1/contacts/42/facts"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.evidence[0].kind").value("CITED_WEB_ANSWER"))
                .andExpect(jsonPath("$.evidence[0].primaryObservationKey").value(obsKey))
                .andExpect(jsonPath("$.confidence").doesNotExist())
                .andExpect(jsonPath("$.modelConfidence").doesNotExist())
                .andExpect(jsonPath("$.evidence[0].confidence").doesNotExist())
                .andExpect(jsonPath("$.evidence[0].modelConfidence").doesNotExist())
                .andExpect(jsonPath("$.score").doesNotExist())
                .andExpect(jsonPath("$.weight").doesNotExist())
                .andRespond(withSuccess(
                        "{\"success\":true,\"data\":{\"stored\":true,\"status\":\"PROPOSED\",\"band\":\"POSSIBLE\"}}",
                        MediaType.APPLICATION_JSON));

        FactProposalBody body = new FactProposalBody(
                "title",
                "VP of Engineering",
                EnrichmentModels.ENRICHMENT_METHOD,
                List.of(new FactEvidenceBody("CITED_WEB_ANSWER", "https://acme.example/team",
                        Instant.parse("2026-12-09T18:00:00Z"), "VP of Engineering", obsKey)));

        FactWriteOutcome outcome = client.proposeFact(SubjectType.CONTACT, 42L, body);
        assertThat(outcome.accepted()).isTrue();
        server.verify();
    }

    @Test
    void rejectsOversizedPrimaryObservationKeyBeforeHttpCall() {
        String oversized = "obs:" + "a".repeat(260);
        FactProposalBody bad = new FactProposalBody(
                "title",
                "CTO",
                EnrichmentModels.ENRICHMENT_METHOD,
                List.of(new FactEvidenceBody("CITED_WEB_ANSWER", "https://acme.example",
                        Instant.now(), "CTO", oversized)));

        assertThatThrownBy(() -> client.proposeFact(SubjectType.CONTACT, 42L, bad))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("primaryObservationKey");
    }
}
