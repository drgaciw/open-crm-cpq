package com.opencrm.pricing.managed;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("unit")
class PolicyRegistryTest {

    private static final String TENANT = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    private static final String OTHER = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";
    private static final LocalDate JAN = LocalDate.of(2026, 1, 1);
    private static final LocalDate JUL = LocalDate.of(2026, 7, 1);
    private static final LocalDate NEXT = LocalDate.of(2027, 1, 1);

    private final AtomicReference<String> compilerVersion = new AtomicReference<>("v1");
    private PolicyCompiler compiler;
    private MemoryManagedPolicyStore store;
    private PolicyRegistry registry;

    @BeforeEach
    void setUp() {
        compiler = mock(PolicyCompiler.class);
        when(compiler.compile(any())).thenReturn("package managed;");
        when(compiler.digest(any())).thenAnswer(invocation -> compilerVersion.get() + ":" + canonical(invocation.getArgument(0)));
        store = new MemoryManagedPolicyStore();
        registry = new PolicyRegistry(compiler, store, new ManagedPolicyAuth(),
                new ManagedPolicyProperties(true, TENANT + ", other"));
    }

    @AfterEach
    void clearActor() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("a draft is immutable, authored by the token, and allows comparison before submission")
    void draftIsOwnedByTheHumanWhoCreatedIt() {
        as(TENANT, "author", "DealDesk");
        PolicyRevision draft = registry.createDraft(policy("SEAT", "US", null, null, JAN, NEXT));

        assertThat(draft.status()).isEqualTo("DRAFT");
        assertThat(draft.version()).isEqualTo(1);
        assertThat(draft.author()).isEqualTo(oid("author"));
        assertThat(draft.approver()).isNull();
        assertThat(draft.digest()).startsWith("v1:");
        assertThat(draft.actions()).containsExactly("submit", "compare");
        assertThat(draft.definition().key()).isEqualTo("SEAT");
    }

    @Test
    void submissionRequiresSuccessfulComparisonOfThisRevision() {
        as(TENANT, "author", "DealDesk");
        PolicyRevision draft = registry.createDraft(policy("SEAT", "US", null, null, JAN, NEXT));
        assertThatThrownBy(() -> registry.submit(draft.id(), draft.digest()))
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo("COMPARISON_REQUIRED");
    }

    @Test
    @DisplayName("identity without DealDesk never reaches the compiler")
    void createRequiresDealDeskHuman() {
        as(TENANT, "seller", "CPQ.User");
        assertThatThrownBy(() -> registry.createDraft(policy("SEAT", "US", null, null, JAN, NEXT)))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(PolicyRegistry.ROLE_FORBIDDEN);
        verify(compiler, never()).compile(any());
    }

    @Test
    void aPlaceholderOrMalformedObjectIdCannotAuthorADraft() {
        for (String invalid : List.of("system", "placeholder", "1-2-3-4-5")) {
            Jwt jwt = Jwt.withTokenValue("fixture").header("alg", "none")
                    .subject("author").claim("tid", TENANT).claim("oid", invalid)
                    .claim("scp", "access_as_user").build();
            SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(
                    jwt, human(TENANT, "author", "DealDesk").getAuthorities()));
            assertThatThrownBy(() -> registry.createDraft(policy("SEAT", "US", null, null, JAN, NEXT)))
                    .extracting(ex -> ((BusinessException) ex).getErrorCode())
                    .isEqualTo(PolicyRegistry.ACTOR_REQUIRED);
        }
        verify(compiler, never()).compile(any());
    }

    @Test
    @DisplayName("a service principal cannot publish even with the Admin role")
    void servicePrincipalIsNotAHuman() {
        SecurityContextHolder.getContext().setAuthentication(service(TENANT, "quote-service", "Admin"));
        assertThatThrownBy(() -> registry.createDraft(policy("SEAT", "US", null, null, JAN, NEXT)))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(PolicyRegistry.ACTOR_REQUIRED);
        assertThat(registry.liveEnabled()).isTrue();
    }

    @Test
    @DisplayName("a new draft supersedes pending approvals for that key and leaves other keys alone")
    void newDraftInvalidatesPendingApprovals() {
        PolicyRevision approved = approve(policy("SEAT", "US", null, null, JAN, NEXT));
        PolicyRevision other = approve(policy("SUPPORT", "US", null, null, JAN, NEXT));

        as(TENANT, "author", "DealDesk");
        PolicyRevision replacement = registry.createDraft(policy("SEAT", "EU", null, null, JAN, NEXT));

        PolicyRevision stale = registry.candidate(approved.id(), approved.digest());
        PolicyRevision kept = registry.candidate(other.id(), other.digest());
        assertThat(replacement.version()).isEqualTo(2);
        assertThat(stale.status()).isEqualTo("SUPERSEDED");
        assertThat(stale.approver()).isEqualTo(oid("finance"));
        assertThat(stale.definition()).isEqualTo(approved.definition());
        assertThat(stale.actions()).isEmpty();
        assertThat(kept.status()).isEqualTo("APPROVED");
        as(TENANT, "publisher", "Admin");
        assertThatThrownBy(() -> registry.publish(approved.id(), approved.digest()))
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(PolicyRegistry.INVALID_STATE);
    }

    @Test
    @DisplayName("submit, approve, and publish require the digest and three different humans")
    void lifecycleRequiresDigestAndDistinctHumans() {
        as(TENANT, "author", "DealDesk", "CFO", "Admin");
        PolicyRevision draft = registry.createDraft(policy("SEAT", "US", null, null, JAN, NEXT));

        assertThatThrownBy(() -> registry.submit(draft.id(), " "))
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(PolicyRegistry.DIGEST_REQUIRED);
        assertThatThrownBy(() -> registry.submit(draft.id(), "nope"))
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(PolicyRegistry.DIGEST_MISMATCH);
        as(TENANT, "other-desk", "DealDesk");
        assertThatThrownBy(() -> registry.submit(draft.id(), draft.digest()))
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(PolicyRegistry.AUTHOR_MISMATCH);

        as(TENANT, "author", "DealDesk", "CFO", "Admin");
        compare(draft);
        PolicyRevision submitted = registry.submit(draft.id(), draft.digest());
        assertThat(submitted.status()).isEqualTo("SUBMITTED");
        assertThat(submitted.actions()).isEmpty();
        assertThatThrownBy(() -> registry.approve(draft.id(), draft.digest()))
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(PolicyRegistry.DISTINCT_HUMAN_REQUIRED);

        as(TENANT, "finance", "CFO", "Admin");
        assertThat(registry.candidate(draft.id(), draft.digest()).actions()).containsExactly("approve", "compare");
        PolicyRevision approved = registry.approve(draft.id(), draft.digest());
        assertThat(approved.approver()).isEqualTo(oid("finance"));
        assertThat(approved.actions()).isEmpty();
        assertThatThrownBy(() -> registry.publish(draft.id(), draft.digest()))
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(PolicyRegistry.DISTINCT_HUMAN_REQUIRED);

        compilerVersion.set("v2");
        as(TENANT, "publisher", "Admin");
        assertThatThrownBy(() -> registry.publish(draft.id(), draft.digest()))
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(PolicyRegistry.DIGEST_MISMATCH);
        compilerVersion.set("v1");
        PolicyRevision published = registry.publish(draft.id(), draft.digest());
        assertThat(published.status()).isEqualTo("PUBLISHED");
        assertThat(published.actions()).containsExactly("compare");
    }

    @Test
    @DisplayName("publish needs the line-rule flag and the tenant allowlist")
    void publishStaysOffUnlessTheTenantIsLive() {
        PolicyRegistry dark = new PolicyRegistry(compiler, store, new ManagedPolicyAuth(),
                new ManagedPolicyProperties(false, TENANT));
        PolicyRevision approved = approve(policy("SEAT", "US", null, null, JAN, NEXT));
        as(TENANT, "publisher", "Admin");
        assertThat(dark.liveEnabled()).isFalse();
        assertThatThrownBy(() -> dark.publish(approved.id(), approved.digest()))
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(PolicyRegistry.MANAGED_POLICY_DISABLED);
        assertThat(dark.resolve(JAN, "US", "ENT", "NEW")).isEmpty();

        PolicyRegistry unlisted = new PolicyRegistry(compiler, new MemoryManagedPolicyStore(), new ManagedPolicyAuth(),
                new ManagedPolicyProperties(true, ""));
        as(TENANT, "publisher", "Admin");
        assertThat(unlisted.liveEnabled()).isFalse();
    }

    @Test
    @DisplayName("rollback clones a snapshot into a new draft and does not edit the published row")
    void rollbackClonesThroughANewDraft() {
        PolicyRevision published = publish(policy("SEAT", "US", null, null, JAN, NEXT));
        as(TENANT, "author", "DealDesk");
        PolicyRevision clone = registry.createDraft(published.definition());

        assertThat(clone.id()).isNotEqualTo(published.id());
        assertThat(clone.version()).isEqualTo(2);
        assertThat(clone.status()).isEqualTo("DRAFT");
        assertThat(clone.author()).isEqualTo(oid("author"));
        assertThat(clone.definition()).isEqualTo(published.definition());
        as(TENANT, "finance", "CFO");
        PolicyRevision stillPublished = registry.candidate(published.id(), published.digest());
        assertThat(stillPublished.status()).isEqualTo("PUBLISHED");
        assertThat(stillPublished.definition()).isEqualTo(published.definition());
    }

    @Test
    @DisplayName("full cover supersedes, partial overlap and crossed scopes are rejected")
    void publishGuardsScopeAndDateAmbiguity() {
        PolicyRevision broad = publish(policy("SEAT", "US", null, null, JAN, NEXT));
        PolicyRevision nested = publish(policy("SEAT", "US", "ENT", null, JAN, JUL));
        assertThat(nested.status()).isEqualTo("PUBLISHED");
        assertThat(registry.wouldBeShadowed(broad, nested)).isTrue();
        assertThat(registry.wouldBeShadowed(nested, broad)).isFalse();
        assertThat(registry.wouldBeShadowed(nested, nested)).isFalse();
        assertThat(registry.resolve(JAN, "US", "ENT", "NEW").orElseThrow().id()).isEqualTo(nested.id());
        assertThat(registry.resolve(JUL, "US", "ENT", "NEW").orElseThrow().id()).isEqualTo(broad.id());
        assertThat(registry.resolve(JUL, "US", "ENT", "NEW").orElseThrow().definition().key()).isEqualTo("SEAT");
        assertThat(registry.resolve(JAN, "EU", "ENT", "NEW")).isEmpty();

        PolicyRevision adjacent = publish(policy("SEAT", "EU", null, null, JUL, NEXT));
        assertThat(registry.resolve(JUL, "EU", null, "NEW").orElseThrow().id()).isEqualTo(adjacent.id());
        assertThat(registry.resolve(JAN, "EU", null, "NEW")).isEmpty();

        PolicyDefinition partial = policy("SEAT", "US", null, null, JUL, NEXT);
        assertThatThrownBy(() -> publish(partial))
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(PolicyRegistry.SCOPE_OVERLAP);

        assertThatThrownBy(() -> publish(policy("SUPPORT", null, "ENT", null, JAN, NEXT)))
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(PolicyRegistry.AMBIGUOUS_POLICY);

        PolicyRevision replacement = publish(policy("SEAT", "US", null, null, JAN, null));
        as(TENANT, "finance", "CFO");
        assertThat(registry.candidate(broad.id(), broad.digest()).status()).isEqualTo("SUPERSEDED");
        assertThat(replacement.status()).isEqualTo("PUBLISHED");
        assertThat(registry.history()).extracting(PolicyRevision::status)
                .contains("SUPERSEDED", "PUBLISHED");
    }

    @Test
    @DisplayName("a tied published snapshot fails closed instead of picking one")
    void resolveRejectsATieTheStoreAlreadyHolds() {
        publish(policy("SEAT", "US", null, null, JAN, JUL));
        publish(policy("SUPPORT", "US", null, null, JUL, NEXT));
        store.forcePublished(new ManagedPolicyRow(
                900, TENANT, "SUPPORT", 9, "PUBLISHED",
                policy("SUPPORT", "US", null, null, JAN, JUL), "forced", oid("publisher"), oid("finance")));

        as(TENANT, "seller", "CPQ.User");
        assertThatThrownBy(() -> registry.resolve(JAN, "US", "SMB", "NEW"))
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(PolicyRegistry.AMBIGUOUS_POLICY);
        assertThat(registry.resolve(JUL, "US", "SMB", "NEW")).isPresent();
    }

    @Test
    @DisplayName("another tenant cannot read or transition a revision")
    void revisionsAreTenantIsolated() {
        PolicyRevision draft = approve(policy("SEAT", "US", null, null, JAN, NEXT));
        as(OTHER, "publisher", "Admin");
        assertThat(registry.history()).isEmpty();
        assertThatThrownBy(() -> registry.candidate(draft.id(), draft.digest()))
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(PolicyRegistry.NOT_FOUND);
        assertThat(registry.resolve(JAN, "US", null, null)).isEmpty();
    }

    @Test
    @DisplayName("two publishers of one revision leave a single published row")
    void concurrentPublishIsSingleWinner() throws Exception {
        PolicyRevision approved = approve(policy("SEAT", "US", null, null, JAN, NEXT));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<Object> first = pool.submit(() -> publishOnce(start, approved));
            Future<Object> second = pool.submit(() -> publishOnce(start, approved));
            start.countDown();
            Object left = first.get();
            Object right = second.get();
            assertThat(List.of(left, right)).anyMatch(PolicyRevision.class::isInstance);
            assertThat(List.of(left, right)).anyMatch(BusinessException.class::isInstance);
        } finally {
            pool.shutdownNow();
        }
        as(TENANT, "finance", "CFO");
        assertThat(registry.history().stream().filter(row -> "PUBLISHED".equals(row.status()))).hasSize(1);
    }

    @Test
    @DisplayName("sellers can resolve a live snapshot but cannot preview a draft")
    void previewIsManagementOnly() {
        PolicyRevision published = publish(policy("SEAT", "US", null, null, JAN, NEXT));
        as(TENANT, "seller", "CPQ.User");
        assertThat(registry.resolve(JAN, "US", "ENT", "NEW").orElseThrow().id()).isEqualTo(published.id());
        assertThat(registry.resolve(JAN, "US", "ENT", "NEW").orElseThrow().actions()).isEmpty();
        assertThatThrownBy(() -> registry.candidate(published.id(), published.digest()))
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(PolicyRegistry.ROLE_FORBIDDEN);
    }

    private Object publishOnce(CountDownLatch start, PolicyRevision approved) throws InterruptedException {
        as(TENANT, "publisher", "Admin");
        start.await();
        try {
            return registry.publish(approved.id(), approved.digest());
        } catch (BusinessException ex) {
            return ex;
        }
    }

    private void compare(PolicyRevision draft) {
        String token = registry.beginComparison(draft.id(), draft.digest());
        registry.recordComparison(draft.id(), draft.digest(), token);
    }

    @Test
    void failedRetryInvalidatesEarlierSuccessAndLateCompletions() {
        as(TENANT, "author", "DealDesk");
        PolicyRevision draft = registry.createDraft(policy("SEAT", "US", null, null, JAN, NEXT));
        compare(draft);
        String earlier = registry.beginComparison(draft.id(), draft.digest());
        registry.beginComparison(draft.id(), draft.digest());
        assertThatThrownBy(() -> registry.recordComparison(draft.id(), draft.digest(), earlier))
                .extracting(ex -> ((BusinessException) ex).getErrorCode()).isEqualTo(PolicyRegistry.COMPARISON_REQUIRED);
        assertThatThrownBy(() -> registry.submit(draft.id(), draft.digest()))
                .extracting(ex -> ((BusinessException) ex).getErrorCode()).isEqualTo(PolicyRegistry.COMPARISON_REQUIRED);
        compare(draft);
        var row = store.find(TENANT, draft.id()).orElseThrow();
        var receipt = store.comparison(row).orElseThrow();
        store.saveComparison(row, new ManagedPolicyStore.Comparison(receipt.token(), receipt.baseline(),
                java.time.Instant.now().minusSeconds(1801)));
        assertThatThrownBy(() -> registry.submit(draft.id(), draft.digest()))
                .extracting(ex -> ((BusinessException) ex).getErrorCode()).isEqualTo(PolicyRegistry.COMPARISON_REQUIRED);
    }

    @Test
    void concurrentReleaseInvalidatesSignoffAndCompilerDriftFailsClosed() {
        PolicyRevision pending = approve(policy("SEAT", "US", null, null, JAN, NEXT));
        publish(policy("SUPPORT", "US", "ENT", null, JAN, NEXT));
        assertThatThrownBy(() -> registry.publish(pending.id(), pending.digest()))
                .extracting(ex -> ((BusinessException) ex).getErrorCode()).isEqualTo(PolicyRegistry.COMPARISON_REQUIRED);
        compilerVersion.set("v2");
        assertThatThrownBy(() -> registry.resolve(JAN, "US", "ENT", null))
                .extracting(ex -> ((BusinessException) ex).getErrorCode()).isEqualTo(PolicyRegistry.DIGEST_MISMATCH);
    }

    private PolicyRevision approve(PolicyDefinition definition) {
        as(TENANT, "author", "DealDesk");
        PolicyRevision draft = registry.createDraft(definition);
        compare(draft);
        PolicyRevision submitted = registry.submit(draft.id(), draft.digest());
        as(TENANT, "finance", "CFO");
        return registry.approve(submitted.id(), submitted.digest());
    }

    private PolicyRevision publish(PolicyDefinition definition) {
        PolicyRevision approved = approve(definition);
        as(TENANT, "publisher", "Admin");
        return registry.publish(approved.id(), approved.digest());
    }

    private static PolicyDefinition policy(String key, String region, String segment, String dealType,
                                           LocalDate start, LocalDate end) {
        return new PolicyDefinition(key, key, start, end, region, segment, dealType, List.of());
    }

    private static String canonical(PolicyDefinition definition) {
        return definition.key() + "|" + definition.effectiveDate() + "|" + definition.expirationDate()
                + "|" + definition.region() + "|" + definition.segment() + "|" + definition.dealType();
    }

    private static void as(String tenant, String subject, String... roles) {
        SecurityContextHolder.getContext().setAuthentication(human(tenant, subject, roles));
    }

    private static JwtAuthenticationToken human(String tenant, String subject, String... roles) {
        Jwt jwt = Jwt.withTokenValue("fixture")
                .header("alg", "none")
                .subject(subject)
                .claim("tid", tenant)
                .claim("oid", oid(subject))
                .claim("scp", "access_as_user")
                .build();
        return new JwtAuthenticationToken(jwt, List.of(roles).stream()
                .map(role -> new SimpleGrantedAuthority(EntraRoleAuthorities.authorityFor(role)))
                .toList());
    }

    private static JwtAuthenticationToken service(String tenant, String clientId, String role) {
        Jwt jwt = Jwt.withTokenValue("fixture")
                .header("alg", "none")
                .subject(clientId)
                .claim("tid", tenant)
                .claim("oid", oid("service:" + clientId))
                .claim("idtyp", "app")
                .build();
        return new JwtAuthenticationToken(jwt,
                List.of(new SimpleGrantedAuthority(EntraRoleAuthorities.authorityFor(role))));
    }

    private static String oid(String subject) {
        return UUID.nameUUIDFromBytes(("oid:" + subject).getBytes(StandardCharsets.UTF_8)).toString();
    }
}
