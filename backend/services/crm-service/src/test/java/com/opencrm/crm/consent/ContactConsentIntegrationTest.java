package com.opencrm.crm.consent;

import com.opencrm.crm.BaseIntegrationTest;
import com.opencrm.crm.contact.Contact;
import com.opencrm.crm.contact.ContactRepository;
import com.opencrm.crm.fields.FixtureTenants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-308 on Postgres: V24 contact_consent, the append-only trigger, the ConsentRecorded outbox rows and
 * the cross-tenant negative path (DoD C17/P03). Docker is required. Fixture data only.
 */
@Tag("integration")
@Tag("docker")
@DisplayName("DRG-308: contact consent on Postgres")
class ContactConsentIntegrationTest extends BaseIntegrationTest {

    private static final String TOPIC = "cpq.crm.contact.consent-recorded";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ContactRepository contactRepository;
    @Autowired
    private ContactConsentService consentService;
    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("AC1-AC3: record then revoke appends two rows, emits two ConsentRecorded rows, revoke is immediate")
    void recordThenRevoke() throws Exception {
        Contact contact = contactRepository.saveAndFlush(contact());
        signIn(FixtureTenants.A, "oid-fixture-a");

        mockMvc.perform(post("/api/v1/contacts/{id}/consents", contact.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"purpose\":\"marketing_email\",\"source\":\"web_form\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("GRANTED"));
        assertThat(consentService.isGranted(contact.getId(), "marketing_email", FixtureTenants.A)).isTrue();

        mockMvc.perform(post("/api/v1/contacts/{id}/consents/marketing_email/revoke", contact.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":\"unsubscribe_link\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REVOKED"));
        assertThat(consentService.isGranted(contact.getId(), "marketing_email", FixtureTenants.A)).isFalse();

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT tenant_id, purpose, status, source, principal, occurred_at FROM contact_consent "
                        + "WHERE contact_id = ? ORDER BY id", contact.getId());
        assertThat(rows).extracting(row -> row.get("status")).containsExactly("GRANTED", "REVOKED");
        assertThat(rows).extracting(row -> row.get("source")).containsExactly("web_form", "unsubscribe_link");
        assertThat(rows).allSatisfy(row -> {
            assertThat(row.get("tenant_id")).isEqualTo(FixtureTenants.A);
            assertThat(row.get("purpose")).isEqualTo("marketing_email");
            assertThat(row.get("principal")).isEqualTo("oid-fixture-a");
            assertThat(row.get("occurred_at")).isNotNull();
        });

        List<Map<String, Object>> events = jdbc.queryForList(
                "SELECT event_type, aggregate_type, payload FROM outbox_events WHERE aggregate_id = ? AND topic = ? "
                        + "ORDER BY id", contact.getUuid(), TOPIC);
        assertThat(events).hasSize(2);
        // This outbox stores the topic as event_type (see CrmOutboxRows).
        assertThat(events).extracting(row -> row.get("event_type")).containsOnly(TOPIC);
        assertThat(events).extracting(row -> row.get("aggregate_type")).containsOnly("Contact");
        assertThat(events.get(0).get("payload").toString()).contains("\"status\":\"GRANTED\"")
                .contains("marketing_email").contains(FixtureTenants.A);
        assertThat(events.get(1).get("payload").toString()).contains("\"status\":\"REVOKED\"");
        // ids only: no name or email in the consent event
        assertThat(events.get(0).get("payload").toString()).doesNotContain("Fixture").doesNotContain("@");
    }

    @Test
    @DisplayName("AC2: the consent ledger is append-only; UPDATE and DELETE are rejected by the database")
    void ledgerIsAppendOnly() throws Exception {
        Contact contact = contactRepository.saveAndFlush(contact());
        signIn(FixtureTenants.A, "oid-fixture-a");
        mockMvc.perform(post("/api/v1/contacts/{id}/consents", contact.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"purpose\":\"profiling\",\"source\":\"sales_call\"}"))
                .andExpect(status().isCreated());

        assertThatThrownBy(() -> jdbc.update("UPDATE contact_consent SET status = 'REVOKED' WHERE contact_id = ?",
                contact.getId()))
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM contact_consent WHERE contact_id = ?", contact.getId()))
                .hasMessageContaining("append-only");
    }

    @Test
    @DisplayName("C17/P03: tenant B cannot read or revoke tenant A's consent")
    void crossTenantReadAndRevokeFail() throws Exception {
        Contact contact = contactRepository.saveAndFlush(contact());
        signIn(FixtureTenants.A, "oid-fixture-a");
        mockMvc.perform(post("/api/v1/contacts/{id}/consents", contact.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"purpose\":\"marketing_email\",\"source\":\"web_form\"}"))
                .andExpect(status().isCreated());

        signIn(FixtureTenants.B, "oid-fixture-b");
        mockMvc.perform(get("/api/v1/contacts/{id}/consents", contact.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());
        mockMvc.perform(get("/api/v1/contacts/{id}/consents", contact.getId()).param("tenant", FixtureTenants.A))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/contacts/{id}/consents/marketing_email/revoke", contact.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":\"unsubscribe_link\"}"))
                .andExpect(status().isNotFound());
        assertThat(consentService.isGranted(contact.getId(), "marketing_email", FixtureTenants.B)).isFalse();

        assertThat(consentService.isGranted(contact.getId(), "marketing_email", FixtureTenants.A)).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM contact_consent WHERE contact_id = ?", Long.class,
                contact.getId())).isEqualTo(1L);
    }

    private static Contact contact() {
        Contact contact = new Contact();
        contact.setFirstName("Fixture");
        contact.setLastName("Person");
        return contact;
    }

    private static void signIn(String tenant, String oid) {
        Jwt jwt = Jwt.withTokenValue("test")
                .header("alg", "none")
                .subject(oid)
                .claim("oid", oid)
                .claim("scp", "user")
                .claim("tid", tenant)
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
    }
}
