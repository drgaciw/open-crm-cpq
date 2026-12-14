package com.opencrm.configuration.session;

import com.opencrm.common.dto.ConfigurationValidationResult;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.configuration.constraint.ConstraintSolver;
import com.opencrm.configuration.mapper.ConfigurationSessionMapper;
import com.opencrm.configuration.mapper.ConfigurationSessionMapperImpl;
import com.opencrm.configuration.model.ConfigurationModel;
import com.opencrm.configuration.model.ConfigurationModelCache;
import com.opencrm.configuration.model.ConfigurationModelCompiler;
import com.opencrm.security.test.TestCallers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * DRG-950: every {@code /api/v1/configurations/{id}} route resolves its session through one tenant- and
 * scoped lookup. Another tenant's session, and a legacy session with no tenant, are 404 for a tenant
 * caller; a caller with no tenant is 403 ({@code CONFIGURATION_TENANT_REQUIRED}, the DRG-429 rule). DRG-973 removed
 * the DRG-950 owner-only mutation rule (drg ruling 2026-12-06, roles only): within the tenant, role checks in the
 * filter chain are the access control, so any caller in the tenant may read or change a session.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("DRG-950/DRG-973 configuration session access: tenant isolation, no owner scoping")
class ConfigurationSessionAccessTest {

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final long ID = 7L;

    @Mock
    private ConfigurationSessionRepository sessionRepository;
    @Mock
    private ConstraintSolver constraintSolver;
    @Mock
    private OutboxEventPublisher outboxEventPublisher;
    @Mock
    private ConfigurationModelCache configurationModelCache;
    @Mock
    private ConfigurationModelCompiler configurationModelCompiler;
    @Spy
    private ConfigurationSessionMapper sessionMapper = new ConfigurationSessionMapperImpl();
    @InjectMocks
    private ConfigurationSessionService sessionService;

    @BeforeEach
    void permissiveSolver() {
        lenient().when(constraintSolver.evaluate(any())).thenReturn(ConfigurationValidationResult.ok());
        lenient().when(constraintSolver.availableOptionIds(any())).thenReturn(List.of());
        lenient().when(constraintSolver.defaultSelections(any()))
                .thenReturn(new ConstraintSolver.DefaultsResult(java.util.Map.of(), List.of(), false));
        lenient().when(sessionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(configurationModelCache.getOrCompile(any(), any()))
                .thenReturn(new ConfigurationModel("PROD-001", "rules-v1", Instant.now()));
    }

    @AfterEach
    void signOut() {
        TestCallers.clear();
    }

    /** A route under {@code /api/v1/configurations/{id}}, as the controller calls the service. */
    record Route(String name, boolean mutates, BiConsumer<ConfigurationSessionService, Long> call) {
        @Override
        public String toString() {
            return name;
        }
    }

    static Stream<Route> routes() {
        return Stream.of(
                new Route("GET /{id}", false, (configurationSessionService, sessionId) -> configurationSessionService.getById(sessionId)),
                new Route("POST /{id}/selections", true, (s, id) -> s.addSelection(id, "color", "red")),
                new Route("DELETE /{id}/selections/{optionKey}", true, (s, id) -> s.removeSelection(id, "color")),
                new Route("POST /{id}/validate", true, (configurationSessionService, sessionId) -> configurationSessionService.validate(sessionId)),
                new Route("POST /{id}/defaults", true, (configurationSessionService, sessionId) -> configurationSessionService.applyDefaults(sessionId)),
                new Route("POST /{id}/complete", true, (configurationSessionService, sessionId) -> configurationSessionService.complete(sessionId)),
                new Route("POST /{id}/freeze", true, (configurationSessionService, sessionId) -> configurationSessionService.freeze(sessionId)),
                new Route("POST /{id}/cancel", true, (configurationSessionService, sessionId) -> configurationSessionService.cancel(sessionId)));
    }

    static Stream<Route> mutatingRoutes() {
        return routes().filter(item -> item.mutates());
    }

    static Stream<Arguments> routesAndForeignTenants() {
        return routes().flatMap(route -> Stream.of(
                Arguments.of(route, TENANT_A),
                Arguments.of(route, null)));
    }

    private static ConfigurationSession session(String ownerActorId, String tenantId) {
        ConfigurationSession s = ConfigurationSession.builder()
                .productId("PROD-001")
                .userId(ownerActorId)
                .tenantId(tenantId)
                .catalogVersion("catalog-v1")
                .ruleSetVersion("rules-v1")
                .status(ConfigurationStatus.IN_PROGRESS)
                .valid(true)
                .selections(new HashMap<>(java.util.Map.of("color", "red")))
                .build();
        s.setId(ID);
        return s;
    }

    @ParameterizedTest(name = "{0}: session in {1} is 404 for a tenant-b caller")
    @MethodSource("routesAndForeignTenants")
    @DisplayName("AC-1/AC-3: another tenant's session, or a null-tenant legacy session, is not found (404)")
    void foreignOrLegacySessionIsNotFound(Route route, String sessionTenant) {
        String alice = TestCallers.signInUserInTenant("alice", TENANT_A, null, "CPQ.User");
        TestCallers.signInUserInTenant("bob", TENANT_B, null, "CPQ.User");
        ConfigurationSession foreign = session(alice, sessionTenant);
        when(sessionRepository.findById(ID)).thenReturn(Optional.of(foreign));

        assertThatThrownBy(() -> route.call().accept(sessionService, ID))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(sessionRepository, never()).save(any());
        verifyNoInteractions(outboxEventPublisher);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("routes")
    @DisplayName("AC-1: a caller with no tenant is forbidden (403), before any lookup")
    void callerWithoutTenantIsForbidden(Route route) {
        TestCallers.signInUser("carol", "CPQ.User");

        assertThatThrownBy(() -> route.call().accept(sessionService, ID))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(ex.getErrorCode()).isEqualTo("CONFIGURATION_TENANT_REQUIRED");
                });
        verifyNoInteractions(sessionRepository, outboxEventPublisher);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("routes")
    @DisplayName("AC-1: a service token (no person, so no tenant) is forbidden (403)")
    void serviceCallerIsForbidden(Route route) {
        TestCallers.signInServiceInTenant("quote-service", TENANT_A);

        assertThatThrownBy(() -> route.call().accept(sessionService, ID))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(sessionRepository);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("routes")
    @DisplayName("AC-1: an unknown id stays 404 for a tenant caller")
    void unknownIdIsNotFound(Route route) {
        TestCallers.signInUserInTenant("alice", TENANT_A, null, "CPQ.User");
        when(sessionRepository.findById(ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> route.call().accept(sessionService, ID))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("routes")
    @DisplayName("AC-4: the owner, in the session's tenant, is served as before")
    void ownerInTenantIsServed(Route route) {
        String alice = TestCallers.signInUserInTenant("alice", TENANT_A, null, "CPQ.User");
        when(sessionRepository.findById(ID)).thenReturn(Optional.of(session(alice, TENANT_A)));

        assertThatCode(() -> route.call().accept(sessionService, ID)).doesNotThrowAnyException();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("mutatingRoutes")
    @DisplayName("DRG-973 behaviour change: a second user in the same tenant can now mutate the first user's session")
    void secondUserInSameTenantCanNowMutateFirstUsersSession(Route route) {
        String alice = TestCallers.signInUserInTenant("alice", TENANT_A, null, "CPQ.User");
        TestCallers.signInUserInTenant("dave", TENANT_A, null, "DealDesk");
        ConfigurationSession aliceSession = session(alice, TENANT_A);
        when(sessionRepository.findById(ID)).thenReturn(Optional.of(aliceSession));

        assertThatCode(() -> route.call().accept(sessionService, ID)).doesNotThrowAnyException();
        assertThat(aliceSession.getUserId()).as("the recorded creator is not changed").isEqualTo(alice);
    }

    @Test
    @DisplayName("DRG-973: another user in the same tenant may read the session")
    void sameTenantNonOwnerCanRead() {
        String alice = TestCallers.signInUserInTenant("alice", TENANT_A, null, "CPQ.User");
        TestCallers.signInUserInTenant("dave", TENANT_A, null, "CPQ.User");
        when(sessionRepository.findById(ID)).thenReturn(Optional.of(session(alice, TENANT_A)));

        assertThat(sessionService.getById(ID).getId()).isEqualTo(ID);
    }
}
