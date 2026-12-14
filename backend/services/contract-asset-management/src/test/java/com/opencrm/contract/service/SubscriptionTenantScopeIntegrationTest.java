package com.opencrm.contract.service;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.contract.acl.ErpAdapter;
import com.opencrm.contract.config.GlobalExceptionHandler;
import com.opencrm.contract.controller.RampScheduleController;
import com.opencrm.contract.controller.SubscriptionController;
import com.opencrm.contract.domain.Subscription;
import com.opencrm.contract.domain.SubscriptionStatus;
import com.opencrm.contract.repository.SubscriptionRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.function.Executable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-958 on real PostgreSQL: subscription reads and transitions are scoped to the token's tenant. A caller of
 * another tenant, and any caller on a row with no tenant, gets the same 404 as for a missing row; lists leave those
 * rows out; nothing is written, synced or published. A token without {@code tid} is 403 {@code TENANT_REQUIRED}; with
 * no token the calls are not scoped. Access is by role and tenant only: there is no account scoping.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = ContractAssetManagementApplication.class, properties = {
        "spring.profiles.active=test", "spring.kafka.listener.auto-startup=false",
        "opencrm.erp-sync.enabled=false", "opencrm.subscription-ramp.enabled=false",
        "opencrm.outbox.relay.enabled=false"})
class SubscriptionTenantScopeIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(384L * 1024 * 1024));
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=contract");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired SubscriptionController subscriptionApi;
    @Autowired RampScheduleController rampApi;
    @Autowired SubscriptionRepository subscriptions;
    @MockitoBean ErpAdapter erp;

    private final UUID tenantA = UUID.randomUUID();
    private final UUID tenantB = UUID.randomUUID();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void readsOfAnotherTenantAndOfARowWithoutTenantAreNotFound() {
        Subscription mine = save(tenantA, "C-A", SubscriptionStatus.ACTIVE);
        Subscription theirs = save(tenantB, "C-B", SubscriptionStatus.ACTIVE);
        Subscription untenanted = save(null, "C-N", SubscriptionStatus.ACTIVE);
        signIn(tenantA.toString(), "ROLE_CPQ_USER");

        assertThat(subscriptionApi.getById(mine.getId()).getData().getId()).isEqualTo(mine.getId());
        for (Subscription hidden : List.of(theirs, untenanted)) {
            assertNotFound(() -> subscriptionApi.getById(hidden.getId()));
            assertNotFound(() -> rampApi.byId(hidden.getId(), null));
            assertNotFound(() -> rampApi.byNumber(hidden.getSubscriptionNumber(), null));
        }
        assertThat(subscriptionApi.list(PageRequest.of(0, 1000)).getData().getContent())
                .extracting(dto -> dto.getId()).contains(mine.getId())
                .doesNotContain(theirs.getId(), untenanted.getId());
        assertThat(subscriptionApi.getByCustomer("C-B").getData()).isEmpty();
        assertThat(subscriptionApi.getByCustomer("C-N").getData()).isEmpty();
        assertThat(subscriptionApi.getByCustomer("C-A").getData()).hasSize(1);
        assertThat(subscriptionApi.getByStatus(SubscriptionStatus.ACTIVE).getData())
                .extracting(dto -> dto.getId()).contains(mine.getId())
                .doesNotContain(theirs.getId(), untenanted.getId());
        assertThat(rampApi.byNumber(mine.getSubscriptionNumber(), null).getData()).isNotNull();
    }

    @Test
    void anotherTenantCannotActivateSuspendOrCancelAndNothingChanges() {
        Subscription pending = save(tenantB, "C-B1", SubscriptionStatus.PENDING);
        Subscription active = save(tenantB, "C-B2", SubscriptionStatus.ACTIVE);
        Subscription untenanted = save(null, "C-N1", SubscriptionStatus.ACTIVE);
        signIn(tenantA.toString(), "ROLE_DEAL_DESK");

        assertNotFound(() -> subscriptionApi.activate(pending.getId()));
        assertNotFound(() -> subscriptionApi.suspend(active.getId()));
        assertNotFound(() -> subscriptionApi.cancel(active.getId()));
        assertNotFound(() -> subscriptionApi.suspend(untenanted.getId()));
        assertNotFound(() -> subscriptionApi.activate(untenanted.getId()));

        verifyNoInteractions(erp);
        assertThat(subscriptions.findById(pending.getId()).orElseThrow().getStatus()).isEqualTo(SubscriptionStatus.PENDING);
        assertThat(subscriptions.findById(active.getId()).orElseThrow().getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
        assertThat(subscriptions.findById(untenanted.getId()).orElseThrow().getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
    }

    @Test
    void theOwnTenantCanSuspend() {
        Subscription mine = save(tenantA, "C-A3", SubscriptionStatus.ACTIVE);
        signIn(tenantA.toString(), "ROLE_DEAL_DESK");

        assertThat(subscriptionApi.suspend(mine.getId()).getData().getStatus()).isEqualTo(SubscriptionStatus.SUSPENDED);
    }

    @Test
    void aTokenWithoutTenantIsRefusedOnEveryRoute() {
        Subscription any = save(tenantA, "C-A4", SubscriptionStatus.ACTIVE);
        for (String tid : new String[] {null, "", "not-a-guid"}) {
            signIn(tid, "ROLE_CPQ_USER");
            for (Executable call : new Executable[] {
                    () -> subscriptionApi.list(PageRequest.of(0, 5)),
                    () -> subscriptionApi.getById(any.getId()),
                    () -> subscriptionApi.getByCustomer("C-A4"),
                    () -> subscriptionApi.getByStatus(SubscriptionStatus.ACTIVE),
                    () -> subscriptionApi.activate(any.getId()),
                    () -> subscriptionApi.suspend(any.getId()),
                    () -> subscriptionApi.cancel(any.getId()),
                    () -> rampApi.byId(any.getId(), null),
                    () -> rampApi.byNumber(any.getSubscriptionNumber(), null)}) {
                assertThatThrownBy(call::execute).isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo("TENANT_REQUIRED"));
            }
        }
        assertThat(subscriptions.findById(any.getId()).orElseThrow().getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
    }

    @Test
    void withoutATokenTheCallsAreNotScoped() {
        Subscription theirs = save(tenantB, "C-B5", SubscriptionStatus.ACTIVE);
        Subscription untenanted = save(null, "C-N5", SubscriptionStatus.ACTIVE);

        assertThat(subscriptionApi.getById(theirs.getId()).getData().getId()).isEqualTo(theirs.getId());
        assertThat(subscriptionApi.getById(untenanted.getId()).getData().getId()).isEqualTo(untenanted.getId());
        assertThat(subscriptionApi.getByCustomer("C-B5").getData()).hasSize(1);
    }

    /** AC-5: quote-service reads the schedule with a service token that carries Internal.Invoke. */
    @Test
    void anInternalServiceTokenStillReadsTheScheduleById() {
        Subscription untenanted = save(null, "C-N6", SubscriptionStatus.ACTIVE);
        Subscription theirs = save(tenantB, "C-B6", SubscriptionStatus.ACTIVE);
        signInService(tenantA.toString(), "ROLE_INTERNAL_INVOKE");

        assertThat(rampApi.byId(untenanted.getId(), null).getData()).isNotNull();
        assertThat(rampApi.byId(theirs.getId(), null).getData()).isNotNull();
        assertThat(rampApi.internalByNumber(theirs.getSubscriptionNumber(), null).getData()).isNotNull();
    }

    @Test
    void aHiddenSubscriptionAnswers404OverHttp() throws Exception {
        Subscription theirs = save(tenantB, "C-B7", SubscriptionStatus.ACTIVE);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(subscriptionApi, rampApi)
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        signIn(tenantA.toString(), "ROLE_CPQ_USER");

        mvc.perform(get("/api/v1/subscriptions/{id}", theirs.getId())).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/subscriptions/{id}/ramp-schedule", theirs.getId())).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/subscriptions/{id}/cancel", theirs.getId())).andExpect(status().isNotFound());
        signIn(null, "ROLE_CPQ_USER");
        mvc.perform(get("/api/v1/subscriptions/{id}", theirs.getId())).andExpect(status().isForbidden());
    }

    private static void assertNotFound(Executable call) {
        assertThatThrownBy(call::execute).isInstanceOf(ResourceNotFoundException.class);
    }

    private static void signIn(String tid, String authority) {
        Jwt.Builder jwt = Jwt.withTokenValue("t").header("alg", "none").subject("user").claim("oid", "user")
                .claim("scp", "access_as_user");
        if (tid != null) {
            jwt.claim("tid", tid);
        }
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt.build(), List.of(new SimpleGrantedAuthority(authority))));
    }

    private static void signInService(String tid, String authority) {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject("svc").claim("oid", "svc")
                .claim("idtyp", "app").claim("azp", "quote-service").claim("tid", tid).build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority(authority))));
    }

    private Subscription save(UUID tenant, String customer, SubscriptionStatus status) {
        String identity = UUID.randomUUID().toString();
        return subscriptions.saveAndFlush(Subscription.builder().subscriptionNumber("SUB-" + identity)
                .customerId(customer).quoteId(identity).tenantId(tenant).planName("DRG-958 fixture")
                .startDate(LocalDate.now().plusMonths(1)).endDate(LocalDate.now().plusYears(2))
                .status(status).mrr(new BigDecimal("100")).arr(new BigDecimal("1200"))
                .erpSyncStatus("PENDING").build());
    }
}
