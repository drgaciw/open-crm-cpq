package com.opencrm.crm.retention;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.crm.contact.ContactCreateRequest;
import com.opencrm.crm.contact.ContactMapper;
import com.opencrm.crm.contact.ContactRepository;
import com.opencrm.crm.contact.ContactService;
import com.opencrm.crm.organization.OrganizationRepository;
import com.opencrm.crm.outbox.CrmDomainEvents;
import com.opencrm.crm.retention.ArchivePurgeSuppressionDtos.SuppressedContactResponse;
import com.opencrm.crm.retention.ArchivePurgeSuppressionDtos.SuppressedDomainResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@Tag("unit")
@ExtendWith(MockitoExtension.class)
@DisplayName("DRG-516 SuppressionListService unit tests")
class SuppressionListServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-09T12:00:00Z");

    @Mock
    private JdbcTemplate jdbcTemplate;
    @Mock
    private ContactRepository contactRepository;
    @Mock
    private OrganizationRepository organizationRepository;
    @Mock
    private ContactMapper contactMapper;
    @Mock
    private CrmDomainEvents domainEvents;

    private SuppressionListService service;

    @BeforeEach
    void setUp() {
        service = new SuppressionListService(jdbcTemplate, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void hashEmailNormalizesWhitespaceAndCaseToDeterministicSha256Hex() {
        String h1 = service.hashEmail("  Alice.Example@ACME.COM ");
        String h2 = service.hashEmail("alice.example@acme.com");

        assertThat(h1).isEqualTo(h2);
        assertThat(h1).matches("^[0-9a-f]{64}$");
        assertThat(h1).doesNotContain("alice");
    }

    @Test
    void hashEmailRejectsMalformedAddress() {
        assertThatThrownBy(() -> service.hashEmail("not-an-email"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo("INVALID_EMAIL");
    }

    @Test
    void normalizeDomainHandlesEmailsUrlsAndBareDomains() {
        assertThat(service.normalizeDomain("user@WWW.Sub.Example.COM.")).isEqualTo("sub.example.com");
        assertThat(service.normalizeDomain("https://www.Example.org/about?x=1")).isEqualTo("example.org");
        assertThat(service.normalizeDomain("ACME.CO.UK")).isEqualTo("acme.co.uk");

        assertThatThrownBy(() -> service.normalizeDomain("localhost"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo("INVALID_DOMAIN");
    }

    @Test
    void isEmailSuppressedMatchesEmailHashDirectly() {
        String hash = service.hashEmail("alice@acme.com");
        when(jdbcTemplate.queryForObject(
                anyString(), eq(Boolean.class), eq("tenant-a"), eq(hash)))
                .thenReturn(true);

        assertThat(service.isEmailSuppressed("tenant-a", "  ALICE@ACME.COM ")).isTrue();
    }

    @Test
    void isEmailSuppressedFallsBackToSuppressedDomain() {
        String hash = service.hashEmail("bob@blocked.example");
        when(jdbcTemplate.queryForObject(
                anyString(), eq(Boolean.class), eq("tenant-a"), eq(hash)))
                .thenReturn(false);
        when(jdbcTemplate.queryForObject(
                anyString(), eq(Boolean.class), eq("tenant-a"), eq("blocked.example")))
                .thenReturn(true);

        assertThat(service.isEmailSuppressed("tenant-a", "bob@blocked.example")).isTrue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void suppressEmailWritesSha256HashOnlyAndReturnsPiiFreeResponse() {
        String expectedHash = service.hashEmail("privacy@acme.example");
        SuppressedContactResponse stored = new SuppressedContactResponse(
                7L, "tenant-a", expectedHash, "DSAR erasure", NOW, "admin-oid");
        when(jdbcTemplate.queryForObject(
                anyString(), any(RowMapper.class), eq("tenant-a"), eq(expectedHash)))
                .thenReturn(stored);

        SuppressedContactResponse result = service.suppressEmail(
                "tenant-a", "Privacy@Acme.Example", "DSAR erasure", "admin-oid");

        assertThat(result.emailSha256()).isEqualTo(expectedHash);
        assertThat(result.toString()).doesNotContain("privacy@acme.example");
        verify(jdbcTemplate).update(anyString(), eq("tenant-a"), eq(expectedHash), eq("DSAR erasure"), any(), eq("admin-oid"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void suppressDomainNormalizesBeforePersistence() {
        SuppressedDomainResponse stored = new SuppressedDomainResponse(
                9L, "tenant-a", "acme.example", "Account purge", NOW, "admin-oid");
        when(jdbcTemplate.queryForObject(
                anyString(), any(RowMapper.class), eq("tenant-a"), eq("acme.example")))
                .thenReturn(stored);

        SuppressedDomainResponse result = service.suppressDomain(
                "tenant-a", "https://www.ACME.Example/home", "Account purge", "admin-oid");

        assertThat(result.domainNormalized()).isEqualTo("acme.example");
        verify(jdbcTemplate).update(anyString(), eq("tenant-a"), eq("acme.example"), eq("Account purge"), any(), eq("admin-oid"));
    }

    @Test
    void contactServiceCreateRefusesSuppressedEmailWith409IdentitySuppressed() {
        ContactService contactService = new ContactService(
                contactRepository, organizationRepository, contactMapper, domainEvents);
        ReflectionTestUtils.invokeMethod(contactService, "attachSuppressionPort", service);

        Jwt jwt = Jwt.withTokenValue("test")
                .header("alg", "none")
                .subject("user-1")
                .claim("oid", "user-1")
                .claim("scp", "user")
                .claim("tid", "tenant-a")
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));

        String hash = service.hashEmail("suppressed@acme.example");
        when(jdbcTemplate.queryForObject(
                anyString(), eq(Boolean.class), eq("tenant-a"), eq(hash)))
                .thenReturn(true);

        ContactCreateRequest request = ContactCreateRequest.builder()
                .firstName("Alice")
                .lastName("Blocked")
                .email("suppressed@acme.example")
                .build();

        assertThatThrownBy(() -> contactService.create(request))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo("IDENTITY_SUPPRESSED");
                });
        verifyNoInteractions(contactRepository);
    }
}
