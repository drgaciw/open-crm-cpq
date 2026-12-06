package com.opencrm.crm.audit;

import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.dto.SearchAuditTrailQuery;
import com.opencrm.common.exception.ResourceNotFoundException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** DRG-961: audit search takes the tenant from the verified token; a null parameter never matches all rows. */
@ExtendWith(MockitoExtension.class)
class AuditTrailTenantFromTokenTest {

    @Mock
    private AuditTrailService auditTrailService;

    @InjectMocks
    private AuditTrailController controller;

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static void authenticateWithTid(String tid) {
        Jwt.Builder jwt = Jwt.withTokenValue("t").header("alg", "none").subject("alice")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60));
        if (tid != null) {
            jwt.claim("tid", tid);
        } else {
            jwt.claims(c -> c.putAll(Map.of("sub", "alice")));
        }
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt.build()));
    }

    private void search(String requested) {
        controller.search(requested, null, null, null, null, null, PageRequest.of(0, 20));
    }

    @Test
    @DisplayName("no tenant parameter: the token's tid is the filter, never null")
    void tenantFromToken() {
        authenticateWithTid("tenant-a");
        when(auditTrailService.search(any(), any(Pageable.class))).thenReturn(new PageImpl<>(List.of()));
        search(null);
        ArgumentCaptor<SearchAuditTrailQuery> query = ArgumentCaptor.forClass(SearchAuditTrailQuery.class);
        verify(auditTrailService).search(query.capture(), any(Pageable.class));
        assertThat(query.getValue().tenantId()).isEqualTo("tenant-a");
    }

    @Test
    @DisplayName("a tenant parameter that repeats the token's tid is accepted")
    void sameTenantAccepted() {
        authenticateWithTid("tenant-a");
        when(auditTrailService.search(any(), any(Pageable.class))).thenReturn(new PageImpl<>(List.of()));
        search("tenant-a");
        ArgumentCaptor<SearchAuditTrailQuery> query = ArgumentCaptor.forClass(SearchAuditTrailQuery.class);
        verify(auditTrailService).search(query.capture(), any(Pageable.class));
        assertThat(query.getValue().tenantId()).isEqualTo("tenant-a");
    }

    @Test
    @DisplayName("another tenant's id is 404 and the query never runs")
    void foreignTenantIs404() {
        authenticateWithTid("tenant-a");
        assertThatThrownBy(() -> search("tenant-b")).isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(auditTrailService);
    }

    @Test
    @DisplayName("a token with no tid is 404, not an all-tenant search")
    void tokenWithoutTenantIs404() {
        authenticateWithTid(null);
        assertThatThrownBy(() -> search(null)).isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(auditTrailService);
    }

    @Test
    @DisplayName("no JWT in the context (dev mode): the parameter passes through unchanged")
    void noJwtPassesThrough() {
        Page<?> empty = new PageImpl<>(List.of());
        when(auditTrailService.search(any(), any(Pageable.class))).thenAnswer(i -> empty);
        search("tenant-x");
        ArgumentCaptor<SearchAuditTrailQuery> query = ArgumentCaptor.forClass(SearchAuditTrailQuery.class);
        verify(auditTrailService).search(query.capture(), any(Pageable.class));
        assertThat(query.getValue().tenantId()).isEqualTo("tenant-x");
    }
}
