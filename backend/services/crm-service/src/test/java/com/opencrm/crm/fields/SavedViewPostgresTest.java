package com.opencrm.crm.fields;

import com.opencrm.crm.BaseIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-901 / ADR-031 D-06 against the schema installed by CRM Flyway (V23). Cleanup deletes only the saved views and
 * field definitions this test created.
 */
@Tag("integration")
@Tag("docker")
@Import(SavedViewPostgresTest.FixtureConfiguration.class)
class SavedViewPostgresTest extends BaseIntegrationTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class FixtureConfiguration {
        @Bean
        FieldDefinitionController.FixtureAccess fieldRegistryFixtureAccess() {
            return FieldDefinitionController.FixtureAccess.ENABLED;
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final Set<Long> viewIds = new HashSet<>();
    private final Set<Long> definitionIds = new HashSet<>();

    @AfterEach
    void removeRowsThisTestCreated() {
        SecurityContextHolder.clearContext();
        viewIds.forEach(id -> jdbcTemplate.update("DELETE FROM crm.saved_view WHERE id = ?", id));
        definitionIds.forEach(id -> jdbcTemplate.update("DELETE FROM crm.field_definition WHERE id = ?", id));
    }

    @Test
    void ownerCreatesRenamesSharesAndDeletesAViewOverStandardAndCustomKeys() throws Exception {
        long regionId = insertCustomField(FixtureTenants.A, "region_code");

        authenticatePerson("alice");
        MvcResult created = mockMvc.perform(post("/api/v1/saved-views").param("tenant", FixtureTenants.A)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("My accounts", "PRIVATE", "region_code")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.owner").value("alice"))
                .andExpect(jsonPath("$.data.filter[0].key").value("region_code"))
                .andExpect(jsonPath("$.data.sort.direction").value("DESC"))
                .andExpect(jsonPath("$.data.columns[2]").value("region_code"))
                .andReturn();
        long id = idOf(created);

        assertThat(jdbcTemplate.queryForObject("SELECT owner || '|' || visibility || '|' || sort_direction"
                + " FROM crm.saved_view WHERE id = ?", String.class, id)).isEqualTo("alice|private|desc");

        authenticatePerson("bob");
        mockMvc.perform(get("/api/v1/saved-views/" + id).param("tenant", FixtureTenants.A))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/saved-views").param("tenant", FixtureTenants.A).param("entity", "ORGANIZATION"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.id==" + id + ")]").isEmpty());

        authenticatePerson("alice");
        mockMvc.perform(put("/api/v1/saved-views/" + id).param("tenant", FixtureTenants.A)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(update("Team accounts", "TENANT", 0)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Team accounts"))
                .andExpect(jsonPath("$.data.visibility").value("TENANT"))
                .andExpect(jsonPath("$.data.version").value(1));
        mockMvc.perform(put("/api/v1/saved-views/" + id).param("tenant", FixtureTenants.A)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(update("Stale", "TENANT", 0)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SAVED_VIEW_VERSION_CONFLICT"));

        authenticatePerson("bob");
        mockMvc.perform(get("/api/v1/saved-views").param("tenant", FixtureTenants.A).param("entity", "ORGANIZATION"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.id==" + id + ")].name").value("Team accounts"));
        mockMvc.perform(delete("/api/v1/saved-views/" + id).param("tenant", FixtureTenants.A))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("SAVED_VIEW_OWNER_REQUIRED"));
        mockMvc.perform(get("/api/v1/saved-views/" + id).param("tenant", FixtureTenants.B))
                .andExpect(status().isNotFound());

        authenticatePerson("alice");
        mockMvc.perform(delete("/api/v1/saved-views/" + id).param("tenant", FixtureTenants.A))
                .andExpect(status().isNoContent());
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM crm.saved_view WHERE id = ?", Long.class, id))
                .isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM crm.field_definition WHERE id = ?", Long.class,
                regionId)).isEqualTo(1);
    }

    @Test
    void unknownKeysOtherTenantKeysAndDuplicateNamesAreRejected() throws Exception {
        insertCustomField(FixtureTenants.B, "b_only_code");
        authenticatePerson("carol");

        mockMvc.perform(post("/api/v1/saved-views").param("tenant", FixtureTenants.A)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("Bad", "PRIVATE", "no_such_field")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("SAVED_VIEW_UNKNOWN_FIELD"));
        mockMvc.perform(post("/api/v1/saved-views").param("tenant", FixtureTenants.A)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("Other tenant key", "PRIVATE", "b_only_code")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("SAVED_VIEW_UNKNOWN_FIELD"));

        MvcResult first = mockMvc.perform(post("/api/v1/saved-views").param("tenant", FixtureTenants.A)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("Mine", "PRIVATE", "industry")))
                .andExpect(status().isCreated())
                .andReturn();
        idOf(first);
        mockMvc.perform(post("/api/v1/saved-views").param("tenant", FixtureTenants.A)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("Mine", "TENANT", "industry")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SAVED_VIEW_NAME_EXISTS"));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM crm.saved_view WHERE owner = 'carol'", Long.class)).isEqualTo(1);
    }

    private long idOf(MvcResult result) throws Exception {
        String body = result.getResponse().getContentAsString();
        long id = Long.parseLong(body.replaceAll("(?s).*?\"id\":(\\d+).*", "$1"));
        viewIds.add(id);
        return id;
    }

    private long insertCustomField(String tenant, String key) {
        long id = jdbcTemplate.queryForObject("""
                INSERT INTO crm.field_definition
                    (tenant, entity, "key", label, type, required, show_on_record, show_on_list, position, agent_filled)
                VALUES (?, 'organization', ?, 'Custom', 'text', false, true, true, 500, false)
                RETURNING id
                """, Long.class, tenant, key);
        definitionIds.add(id);
        return id;
    }

    private static String body(String name, String visibility, String filterKey) {
        return """
                {"entity":"ORGANIZATION","name":"%s","visibility":"%s",
                 "filter":[{"key":"%s","op":"EQ","value":"EMEA"}],
                 "sort":{"key":"name","direction":"DESC"},"columns":["name","industry","%s"]}
                """.formatted(name, visibility, filterKey, filterKey.equals("industry") ? "city" : filterKey);
    }

    private static String update(String name, String visibility, long version) {
        return """
                {"name":"%s","visibility":"%s","filter":[{"key":"industry","op":"IS_NOT_EMPTY"}],
                 "columns":["name"],"version":%d}
                """.formatted(name, visibility, version);
    }

    private static void authenticatePerson(String oid) {
        Jwt jwt = Jwt.withTokenValue("test").header("alg", "none").subject(oid).claim("oid", oid)
                .claim("scp", "user").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
    }
}
