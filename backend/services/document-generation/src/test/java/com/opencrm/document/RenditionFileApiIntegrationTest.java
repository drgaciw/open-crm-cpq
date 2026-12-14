package com.opencrm.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.opencrm.common.event.KafkaTopics;
import com.opencrm.common.event.OutboxEvent;
import com.opencrm.common.event.OutboxEventRepository;
import com.opencrm.document.render.DocxDocumentRenderer;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import jakarta.servlet.Filter;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.*;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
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
import org.testcontainers.postgresql.PostgreSQLContainer;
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
            "spring.jpa.properties.hibernate.session_factory.statement_inspector="
                    + "com.opencrm.document.RenditionFileApiIntegrationTest$SqlRecorder",
            "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
            "opencrm.security.jwt.audiences=" + TestTokens.AUDIENCE
        })
@Import(TestJwtDecoderConfiguration.class)
@DisplayName("DRG-456: render, store and fetch rendition files over HTTP against PostgreSQL")
class RenditionFileApiIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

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
    @Autowired PlatformTransactionManager transactions;
    /** Spied only to hold two renders open at the same time; it always draws for real. */
    @MockitoSpyBean DocxDocumentRenderer docx;
    private MockMvc mvc;

    /** Records the SQL Hibernate issues, to prove which columns a request reads. */
    public static class SqlRecorder implements StatementInspector {
        @java.io.Serial
        private static final long serialVersionUID = 2954928526121426730L;

        static final List<String> SQL = new CopyOnWriteArrayList<>();

        @Override
        public String inspect(String sql) {
            SQL.add(sql.toLowerCase(Locale.ROOT));
            return sql;
        }
    }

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

        assertThat(renderedEvents(rendition))
                .hasSize(2).allSatisfy(e -> assertThat(e.getPayload())
                        .contains("\"tenantId\":\"tenant-a\"", "\"quoteVersion\":3", "\"sha256\"")
                        .doesNotContain("Muster"));

        assertThatThrownBy(() -> jdbc.update("update document.rendition_files set sha256 = repeat('0', 64)"))
                .hasMessageContaining("immutable");
        assertThatThrownBy(() -> jdbc.update("delete from document.rendition_files"))
                .hasMessageContaining("immutable");
    }

    private List<OutboxEvent> renderedEvents(long rendition) {
        return outbox.findAll().stream()
                .filter(e -> KafkaTopics.DOCUMENT_RENDERED.equals(e.getTopic()))
                .filter(e -> e.getPayload().contains("\"renditionId\":\"" + rendition + "\""))
                .toList();
    }

    /**
     * Sends both requests so that neither can see the other's row before it starts: each render waits inside the
     * renderer until the other arrives there too, or three seconds pass because the other is held back earlier.
     */
    private List<MvcResult> renderTogether(String files, String first, String second) throws Exception {
        CountDownLatch bothRendering = new CountDownLatch(2);
        doAnswer(invocation -> {
            bothRendering.countDown();
            bothRendering.await(3, TimeUnit.SECONDS);
            return invocation.callRealMethod();
        }).when(docx).render(any());
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            List<Future<MvcResult>> results = Stream.of(first, second)
                    .map(body -> pool.submit(() -> mvc.perform(post(files)
                            .header(HttpHeaders.AUTHORIZATION, bearer("tenant-a"))
                            .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn()))
                    .toList();
            return List.of(results.get(0).get(30, TimeUnit.SECONDS), results.get(1).get(30, TimeUnit.SECONDS));
        }
    }

    @Test
    void identicalConcurrentRendersBothGetTheOneStoredFile() throws Exception {
        long rendition = createRendition("tenant-a");
        String files = "/api/v1/documents/renditions/" + rendition + "/files";

        List<MvcResult> results = renderTogether(files, RENDER.formatted("DOCX"), RENDER.formatted("DOCX"));

        assertThat(results).extracting(r -> r.getResponse().getStatus()).containsExactly(200, 200);
        assertThat(firstId(results.get(0).getResponse().getContentAsString()))
                .isEqualTo(firstId(results.get(1).getResponse().getContentAsString()));
        assertThat(jdbc.queryForObject("select count(*) from document.rendition_files where rendition_id = ?",
                Integer.class, rendition)).isEqualTo(1);
        assertThat(renderedEvents(rendition)).hasSize(1);
    }

    @Test
    void differentContentRenderedConcurrentlyIsStillAConflict() throws Exception {
        long rendition = createRendition("tenant-a");
        String files = "/api/v1/documents/renditions/" + rendition + "/files";

        List<MvcResult> results = renderTogether(files, RENDER.formatted("DOCX"),
                RENDER.formatted("DOCX").replace("Lizenz", "Anderes"));

        assertThat(results).extracting(r -> r.getResponse().getStatus()).containsExactlyInAnyOrder(200, 409);
        for (MvcResult result : results) {
            if (result.getResponse().getStatus() == 409) {
                assertThat(result.getResponse().getContentAsString()).contains("RENDITION_IMMUTABLE");
            }
        }
        assertThat(renderedEvents(rendition)).hasSize(1);
    }

    @Test
    void listingFilesNeverReadsTheStoredBytes() throws Exception {
        long rendition = createRendition("tenant-a");
        String files = "/api/v1/documents/renditions/" + rendition + "/files";
        mvc.perform(post(files).header(HttpHeaders.AUTHORIZATION, bearer("tenant-a"))
                .contentType(MediaType.APPLICATION_JSON).content(RENDER.formatted("PDF")))
                .andExpect(status().isOk());
        SqlRecorder.SQL.clear();

        mvc.perform(get(files).header(HttpHeaders.AUTHORIZATION, bearer("tenant-a")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].locale").value("de-DE"))
                .andExpect(jsonPath("$.data[0].sizeBytes").isNumber());

        assertThat(SqlRecorder.SQL).filteredOn(sql -> sql.contains("rendition_files")).isNotEmpty()
                .allSatisfy(sql -> assertThat(sql).doesNotContainPattern("\\.content\\b").doesNotContain("snapshot_json"));
    }

    /**
     * The role rule as the code has it: the three routes need an authenticated person with a tenant. No app role is
     * required, and none is refused for being absent.
     */
    @Test
    void callersWithoutAPersonAndATenantAreRefusedOnEveryRoute() throws Exception {
        long rendition = createRendition("tenant-a");
        String files = "/api/v1/documents/renditions/" + rendition + "/files";
        MvcResult stored = mvc.perform(post(files).header(HttpHeaders.AUTHORIZATION, bearer("tenant-a"))
                .contentType(MediaType.APPLICATION_JSON).content(RENDER.formatted("PDF")))
                .andExpect(status().isOk()).andReturn();
        String content = files + "/" + firstId(stored.getResponse().getContentAsString()) + "/content";
        String noTenant = TestTokens.user("seller", "CPQ.User").tenant("").bearer();
        String application = TestTokens.service("quote-service", "Internal.Invoke").tenant("tenant-a").bearer();

        for (Supplier<MockHttpServletRequestBuilder> route : List.<Supplier<MockHttpServletRequestBuilder>>of(
                () -> post(files).contentType(MediaType.APPLICATION_JSON).content(RENDER.formatted("DOCX")),
                () -> get(files),
                () -> get(content))) {
            mvc.perform(route.get()).andExpect(status().isUnauthorized());
            mvc.perform(route.get().header(HttpHeaders.AUTHORIZATION, noTenant)).andExpect(status().isForbidden());
            mvc.perform(route.get().header(HttpHeaders.AUTHORIZATION, application)).andExpect(status().isForbidden());
        }
        assertThat(renderedEvents(rendition)).hasSize(1);

        String noRole = TestTokens.user("seller").tenant("tenant-a").bearer();
        mvc.perform(post(files).header(HttpHeaders.AUTHORIZATION, noRole)
                .contentType(MediaType.APPLICATION_JSON).content(RENDER.formatted("DOCX")))
                .andExpect(status().isOk());
        mvc.perform(get(files).header(HttpHeaders.AUTHORIZATION, noRole)).andExpect(status().isOk());
        mvc.perform(get(content).header(HttpHeaders.AUTHORIZATION, noRole)).andExpect(status().isOk());
    }

    @Test
    void theRollbackScriptRemovesWhatTheMigrationAdded() throws Exception {
        String script = new ClassPathResource("db/rollback/V1_8__drop_rendition_files.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.execute("set local search_path to document");
            jdbc.execute(script);
            assertThat(jdbc.queryForObject("select to_regclass('document.rendition_files') is null", Boolean.class))
                    .isTrue();
            assertThat(jdbc.queryForObject("select to_regprocedure('document.reject_rendition_file_change()') is null",
                    Boolean.class)).isTrue();
            tx.setRollbackOnly();
        });
    }
}
