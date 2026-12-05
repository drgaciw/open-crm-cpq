package com.opencrm.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.opencrm.common.event.KafkaTopics;
import com.opencrm.common.event.OutboxEventRepository;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import jakarta.servlet.Filter;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Tag("integration")
@Testcontainers
@SpringBootTest(
        classes = DocumentGenerationApplication.class,
        properties = {
            "spring.autoconfigure.exclude="
                    + "com.azure.spring.cloud.autoconfigure.implementation.context.AzureTokenCredentialAutoConfiguration,"
                    + "com.azure.spring.cloud.autoconfigure.implementation.compatibility.AzureCompatibilityVerifierAutoConfiguration,"
                    + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cAutoConfiguration,"
                    + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cResourceServerAutoConfiguration,"
                    + "com.azure.spring.cloud.autoconfigure.implementation.kafka.AzureEventHubsKafkaOAuth2AutoConfiguration",
            "spring.kafka.listener.auto-startup=false",
            "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
            "opencrm.security.jwt.audiences=" + TestTokens.AUDIENCE
        })
@Import(TestJwtDecoderConfiguration.class)
@DisplayName("DRG-456: render, store and fetch rendition files over HTTP against PostgreSQL")
class RenditionFileApiIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=document");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    private static final String RENDER = """
            {"quoteVersion":3,"locale":"de-DE","format":"%s","quote":{"quoteNumber":"Q-1","customerName":"Muster",
             "currency":"EUR","issueDate":"2026-03-05","lines":[{"description":"Lizenz","quantity":2,
             "unitPrice":617.25,"amount":1234.50}],"total":1234.50}}""";

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired OutboxEventRepository outbox;
    private MockMvc mvc;

    @BeforeEach
    void mockMvc() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    private static String bearer(String tenant) {
        return TestTokens.user("seller", "CPQ.User").tenant(tenant).bearer();
    }

    private static long firstId(String body) {
        Matcher matcher = Pattern.compile("\"data\":\\{\"id\":(\\d+)").matcher(body);
        assertThat(matcher.find()).as(body).isTrue();
        return Long.parseLong(matcher.group(1));
    }

    private long createRendition(String tenant) throws Exception {
        MvcResult result = mvc.perform(post("/api/v1/documents/renditions")
                .header(HttpHeaders.AUTHORIZATION, bearer(tenant)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"quoteId\":\"quote-1\",\"customerId\":\"c-1\",\"documentType\":\"QUOTE_PDF\","
                        + "\"context\":{\"region\":\"EU\",\"quoteAttributes\":{}}}"))
                .andExpect(status().isOk()).andReturn();
        return firstId(result.getResponse().getContentAsString());
    }

    @Test
    void renderedFilesAreHashedImmutableAnnouncedAndTenantScoped() throws Exception {
        long rendition = createRendition("tenant-a");
        String files = "/api/v1/documents/renditions/" + rendition + "/files";
        long file = 0;

        for (String format : new String[] {"PDF", "DOCX"}) {
            MvcResult rendered = mvc.perform(post(files).header(HttpHeaders.AUTHORIZATION, bearer("tenant-a"))
                    .contentType(MediaType.APPLICATION_JSON).content(RENDER.formatted(format)))
                    .andExpect(status().isOk()).andReturn();
            file = firstId(rendered.getResponse().getContentAsString());

            MvcResult download = mvc.perform(get(files + "/" + file + "/content")
                    .header(HttpHeaders.AUTHORIZATION, bearer("tenant-a"))).andExpect(status().isOk()).andReturn();
            String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(download.getResponse().getContentAsByteArray()));
            assertThat(download.getResponse().getHeader("X-Content-SHA256")).isEqualTo(hash);
            assertThat(rendered.getResponse().getContentAsString()).contains(hash);

            // Same request again: the stored file, no new row and no new event.
            MvcResult replay = mvc.perform(post(files).header(HttpHeaders.AUTHORIZATION, bearer("tenant-a"))
                    .contentType(MediaType.APPLICATION_JSON).content(RENDER.formatted(format)))
                    .andExpect(status().isOk()).andReturn();
            assertThat(firstId(replay.getResponse().getContentAsString())).isEqualTo(file);

            // Cross-tenant negatives (DoD C17/P03): same ids, other tenant, every new endpoint.
            mvc.perform(get(files + "/" + file + "/content").header(HttpHeaders.AUTHORIZATION, bearer("tenant-b")))
                    .andExpect(status().isNotFound());
        }
        mvc.perform(get(files).header(HttpHeaders.AUTHORIZATION, bearer("tenant-a"))).andExpect(status().isOk());
        mvc.perform(get(files).header(HttpHeaders.AUTHORIZATION, bearer("tenant-b"))).andExpect(status().isNotFound());
        mvc.perform(post(files).header(HttpHeaders.AUTHORIZATION, bearer("tenant-b"))
                .contentType(MediaType.APPLICATION_JSON).content(RENDER.formatted("PDF")))
                .andExpect(status().isNotFound());
        // A tenant's own rendition id does not open another rendition's file.
        long other = createRendition("tenant-b");
        mvc.perform(get("/api/v1/documents/renditions/" + other + "/files/" + file + "/content")
                .header(HttpHeaders.AUTHORIZATION, bearer("tenant-b"))).andExpect(status().isNotFound());

        mvc.perform(get(files)).andExpect(status().isUnauthorized());

        assertThat(outbox.findAll()).filteredOn(e -> KafkaTopics.DOCUMENT_RENDERED.equals(e.getTopic()))
                .hasSize(2).allSatisfy(e -> assertThat(e.getPayload())
                        .contains("\"tenantId\":\"tenant-a\"", "\"quoteVersion\":3", "\"sha256\"")
                        .doesNotContain("Muster"));

        assertThatThrownBy(() -> jdbc.update("update document.rendition_files set sha256 = repeat('0', 64)"))
                .hasMessageContaining("immutable");
        assertThatThrownBy(() -> jdbc.update("delete from document.rendition_files"))
                .hasMessageContaining("immutable");
    }
}
