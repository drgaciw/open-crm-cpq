package com.opencrm.ai.enrichment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.ai.enrichment.EnrichmentModels.ReEnrichInput;
import com.opencrm.ai.enrichment.EnrichmentModels.ReEnrichResponse;
import com.opencrm.ai.task.AgentTask;
import com.opencrm.ai.task.AgentTaskEnqueue;
import com.opencrm.ai.task.AgentTaskService;
import com.opencrm.common.dto.ApiResponse;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-513 AC-1: ContactCreated/OrganizationCreated queue triggers & Re-enrich controller")
class EnrichmentTriggerAndControllerTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final String TENANT_B = "22222222-2222-4222-8222-222222222222";

    private AgentTaskService taskService;
    private EnrichmentProperties properties;
    private EnrichmentEventTrigger trigger;
    private EnrichmentController controller;

    @BeforeEach
    void setUp() {
        taskService = mock(AgentTaskService.class);
        properties = new EnrichmentProperties();
        trigger = new EnrichmentEventTrigger(taskService, properties, new ObjectMapper());
        controller = new EnrichmentController(trigger, properties);

        when(taskService.enqueue(any(AgentTaskEnqueue.class))).thenAnswer(inv -> {
            AgentTaskEnqueue req = inv.getArgument(0);
            AgentTask task = new AgentTask();
            task.setId(UUID.randomUUID());
            task.setTenantId(req.tenantId());
            task.setKind(req.kind());
            task.setSubjectType(req.subjectType());
            task.setSubjectId(req.subjectId());
            return task;
        });
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void contactAndOrganizationCreatedEventsEnqueueDurableTasksWhenTenantEnabled() {
        properties.setEnabled(true);
        properties.setEnabledTenants(Set.of(TENANT_A));

        Optional<AgentTask> contactTask = trigger.handleContactCreatedEvent(
                "{\"tenantId\":\"" + TENANT_A + "\",\"contactId\":42,\"name\":\"Ada\",\"domain\":\"acme.example\"}");
        Optional<AgentTask> orgTask = trigger.handleOrganizationCreatedEvent(
                "{\"tenantId\":\"" + TENANT_A + "\",\"organizationId\":99,\"name\":\"Acme\",\"website\":\"https://acme.example\"}");

        assertThat(contactTask).isPresent();
        assertThat(contactTask.get().getKind()).isEqualTo("enrichment.contact");
        assertThat(contactTask.get().getSubjectType()).isEqualTo("CONTACT");
        assertThat(contactTask.get().getSubjectId()).isEqualTo("42");

        assertThat(orgTask).isPresent();
        assertThat(orgTask.get().getKind()).isEqualTo("enrichment.organization");
        assertThat(orgTask.get().getSubjectType()).isEqualTo("ORGANIZATION");
        assertThat(orgTask.get().getSubjectId()).isEqualTo("99");

        ArgumentCaptor<AgentTaskEnqueue> captor = ArgumentCaptor.forClass(AgentTaskEnqueue.class);
        verify(taskService, org.mockito.Mockito.times(2)).enqueue(captor.capture());
        assertThat(captor.getAllValues().get(0).reason()).isEqualTo("ContactCreated");
        assertThat(captor.getAllValues().get(1).reason()).isEqualTo("OrganizationCreated");
    }

    @Test
    void eventsDoNotEnqueueWhenEnrichmentDisabledByDefault() {
        assertThat(properties.isEnabled()).isFalse();
        Optional<AgentTask> result = trigger.handleContactCreatedEvent(
                "{\"tenantId\":\"" + TENANT_A + "\",\"contactId\":42}");
        assertThat(result).isEmpty();
        verifyNoInteractions(taskService);
    }

    @Test
    void reEnrichReturns403EnrichmentDisabledByDefaultAndForNonAllowlistedTenant() {
        signIn(TENANT_A);
        ResponseEntity<ApiResponse<ReEnrichResponse>> defaultDisabled =
                controller.reEnrichContact(42L, new ReEnrichInput("Ada", "acme.example", null, List.of(), null));
        assertThat(defaultDisabled.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(defaultDisabled.getBody()).isNotNull();
        assertThat(defaultDisabled.getBody().getErrorCode()).isEqualTo(EnrichmentController.ENRICHMENT_DISABLED_CODE);

        properties.setEnabled(true);
        properties.setEnabledTenants(Set.of(TENANT_A));
        signIn(TENANT_B);
        ResponseEntity<ApiResponse<ReEnrichResponse>> otherTenant =
                controller.reEnrichOrganization(99L, null);
        assertThat(otherTenant.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(otherTenant.getBody().getErrorCode()).isEqualTo(EnrichmentController.ENRICHMENT_DISABLED_CODE);
        verifyNoInteractions(taskService);
    }

    @Test
    void reEnrichEnqueuesDurableTaskWhenCallerTenantIsEnabled() {
        properties.setEnabled(true);
        properties.setEnabledTenants(Set.of(TENANT_A));
        signIn(TENANT_A);

        ResponseEntity<ApiResponse<ReEnrichResponse>> response = controller.reEnrichContact(
                42L, new ReEnrichInput("Ada", "acme.example", "ada@acme.example",
                        List.of("https://acme.example/team"), "Manual re-enrich"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().isSuccess()).isTrue();
        assertThat(response.getBody().getData().kind()).isEqualTo("enrichment.contact");
        assertThat(response.getBody().getData().subjectId()).isEqualTo("42");
        assertThat(response.getBody().getData().status()).isEqualTo("ENQUEUED");
    }

    @Test
    void reEnrichRejectsNonPositiveSubjectIdWith400() {
        properties.setEnabled(true);
        properties.setEnabledTenants(Set.of(TENANT_A));
        signIn(TENANT_A);

        ResponseEntity<ApiResponse<ReEnrichResponse>> response = controller.reEnrichOrganization(0L, null);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getErrorCode()).isEqualTo(EnrichmentController.INVALID_SUBJECT_CODE);
        verifyNoInteractions(taskService);
    }

    @Test
    void internalEventIntakeEnqueuesWhenEnabledAndFailsClosedWhenDisabled() {
        signInService("crm-service", EntraRoleAuthorities.authorityFor("Internal.Invoke"));
        String contactEvent = "{\"tenantId\":\"" + TENANT_A + "\",\"contactId\":42,\"name\":\"Ada\",\"domain\":\"acme.example\"}";
        String orgEvent = "{\"tenantId\":\"" + TENANT_A + "\",\"organizationId\":99,\"name\":\"Acme\",\"website\":\"https://acme.example\"}";

        // Disabled by default -> fail closed 403 ENRICHMENT_DISABLED
        ResponseEntity<ApiResponse<ReEnrichResponse>> disabledResp = controller.ingestContactCreatedEvent(contactEvent);
        assertThat(disabledResp.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(disabledResp.getBody().getErrorCode()).isEqualTo(EnrichmentController.ENRICHMENT_DISABLED_CODE);
        verifyNoInteractions(taskService);

        // Enabled for TENANT_A -> 202 ACCEPTED and durable task enqueued
        properties.setEnabled(true);
        properties.setEnabledTenants(Set.of(TENANT_A));

        ResponseEntity<ApiResponse<ReEnrichResponse>> contactResp = controller.ingestContactCreatedEvent(contactEvent);
        assertThat(contactResp.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(contactResp.getBody().getData().kind()).isEqualTo("enrichment.contact");
        assertThat(contactResp.getBody().getData().subjectId()).isEqualTo("42");

        ResponseEntity<ApiResponse<ReEnrichResponse>> orgResp = controller.ingestOrganizationCreatedEvent(orgEvent);
        assertThat(orgResp.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(orgResp.getBody().getData().kind()).isEqualTo("enrichment.organization");
        assertThat(orgResp.getBody().getData().subjectId()).isEqualTo("99");
    }

    @Test
    void internalEventIntakeRejectsAnonymousNonInternalCallerAndMalformedJson() {
        String contactEvent = "{\"tenantId\":\"" + TENANT_A + "\",\"contactId\":42}";

        // Anonymous -> 401
        SecurityContextHolder.clearContext();
        assertThat(controller.ingestContactCreatedEvent(contactEvent).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);

        // Regular user without Internal.Invoke -> 403
        signIn(TENANT_A);
        assertThat(controller.ingestContactCreatedEvent(contactEvent).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);

        // Internal.Invoke with invalid payload -> 400
        signInService("crm-service", EntraRoleAuthorities.authorityFor("Internal.Invoke"));
        assertThat(controller.ingestContactCreatedEvent("{\"tenantId\":\"" + TENANT_A + "\"}").getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        verifyNoInteractions(taskService);
    }

    private static void signInService(String clientId, String authority) {
        Jwt jwt = Jwt.withTokenValue("service-token")
                .header("alg", "none")
                .issuer(TestTokens.ISSUER)
                .subject(clientId)
                .claim("idtyp", "app")
                .claim("azp", clientId)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
        JwtAuthenticationToken auth = new JwtAuthenticationToken(jwt, List.of(() -> authority));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private static void signIn(String tenantId) {
        Jwt jwt = Jwt.withTokenValue("test-token")
                .header("alg", "none")
                .issuer(TestTokens.ISSUER)
                .subject("user-oid-1")
                .claim("oid", "user-oid-1")
                .claim("tid", tenantId)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
        JwtAuthenticationToken auth = new JwtAuthenticationToken(jwt, List.of(() -> "ROLE_CPQ_USER"));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }
}
