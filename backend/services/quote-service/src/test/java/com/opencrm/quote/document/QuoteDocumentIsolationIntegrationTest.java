package com.opencrm.quote.document;

import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.security.CurrentActor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@Testcontainers
@SpringBootTest(classes = QuoteDocumentIsolationIntegrationTest.App.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.properties.hibernate.default_schema=quote", "spring.flyway.enabled=true",
        "spring.flyway.schemas=quote", "spring.flyway.default-schema=quote",
        "spring.datasource.hikari.maximum-pool-size=2", "spring.datasource.hikari.minimum-idle=1",
        "spring.autoconfigure.exclude=com.azure.spring.cloud.autoconfigure.implementation.context.AzureTokenCredentialAutoConfiguration,"
                + "com.azure.spring.cloud.autoconfigure.implementation.compatibility.AzureCompatibilityVerifierAutoConfiguration,"
                + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cAutoConfiguration,"
                + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cResourceServerAutoConfiguration,"
                + "com.azure.spring.cloud.autoconfigure.implementation.kafka.AzureEventHubsKafkaOAuth2AutoConfiguration"
})
@DisplayName("Quote documents tenant and account isolation on PostgreSQL (DRG-952)")
class QuoteDocumentIsolationIntegrationTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableJpaAuditing
    @EntityScan(basePackages = "com.opencrm.quote")
    @EnableJpaRepositories(basePackages = {"com.opencrm.quote.quote", "com.opencrm.quote.lineitem",
            "com.opencrm.quote.document"})
    static class App {
        @Bean
        QuoteDocumentService documentService(QuoteDocumentRepository documents, QuoteRepository quotes,
                QuoteLineItemRepository lines) {
            ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
            resolver.setPrefix("templates/");
            resolver.setSuffix(".html");
            resolver.setTemplateMode("HTML");
            SpringTemplateEngine engine = new SpringTemplateEngine();
            engine.setTemplateResolver(resolver);
            return new QuoteDocumentService(documents, quotes, lines, engine,
                    new CurrentActor("service:quote-service-it", false));
        }
    }

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(256L * 1024 * 1024));
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=quote");
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired QuoteRepository quotes;
    @Autowired QuoteDocumentRepository documents;
    @Autowired QuoteDocumentService service;

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("only a caller who can see the quote can generate, list and download its documents")
    void documentsFollowQuoteVisibility() {
        long quoteId = quotes.saveAndFlush(Quote.builder().quoteNumber("Q-DOC-ISO").name("Isolation")
                .tenantId("tenant-a").customerExternalId("account-a").durationInMonths(12).currency("USD")
                .build()).getId();

        signIn("tenant-a", "account-a");
        long documentId = service.generateDocument(quoteId, DocumentType.PROPOSAL).getId();
        assertThat(service.getDocuments(quoteId)).hasSize(1);
        assertThat(service.getDocumentContent(quoteId, documentId)).isNotEmpty();

        signIn("tenant-b", null);
        assertNotVisible(quoteId, documentId);
        signIn("tenant-a", "account-b");
        assertNotVisible(quoteId, documentId);

        assertThat(documents.findByQuoteIdAndDeletedFalse(quoteId)).hasSize(1);
    }

    private void assertNotVisible(long quoteId, long documentId) {
        assertThatThrownBy(() -> service.generateDocument(quoteId, DocumentType.PROPOSAL))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.getDocuments(quoteId))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.getDocumentContent(quoteId, documentId))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    private static void signIn(String tenantId, String accountId) {
        Jwt.Builder jwt = Jwt.withTokenValue("test-token").header("alg", "none").subject("user")
                .claim("tid", tenantId)
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600));
        if (accountId != null) {
            jwt.claim("account_id", accountId);
        }
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt.build(), List.of(new SimpleGrantedAuthority("ROLE_User"))));
    }
}
