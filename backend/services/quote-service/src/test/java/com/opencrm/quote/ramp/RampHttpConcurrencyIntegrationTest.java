package com.opencrm.quote.ramp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.quote.client.ApprovalRoutingClient;
import com.opencrm.quote.config.GlobalExceptionHandler;
import com.opencrm.quote.config.QuoteLineConcurrencyAdvice;
import com.opencrm.quote.lineitem.*;
import com.opencrm.quote.quote.*;
import jakarta.persistence.EntityManager;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

@Tag("integration")
@Testcontainers
@SpringBootTest(classes = RampHttpConcurrencyIntegrationTest.App.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.profiles.active=test", "opencrm.security.mode=dev", "opencrm.pricing.ramp.enabled=true", "opencrm.kafka.inbox.enabled=false",
                "opencrm.outbox.relay.enabled=false", "spring.kafka.listener.auto-startup=false",
                "spring.jpa.hibernate.ddl-auto=validate", "spring.jpa.properties.hibernate.default_schema=quote",
                "spring.flyway.enabled=true", "spring.flyway.schemas=quote", "spring.flyway.default-schema=quote",
                "spring.datasource.hikari.maximum-pool-size=5",
                "spring.autoconfigure.exclude=com.azure.spring.cloud.autoconfigure.implementation.context.AzureTokenCredentialAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.compatibility.AzureCompatibilityVerifierAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cResourceServerAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.kafka.AzureEventHubsKafkaOAuth2AutoConfiguration"})
class RampHttpConcurrencyIntegrationTest {
    /** Same interim Entra tid the bulk-remove HTTP filter presents. Dev mode has no caller token of its own. */
    static final String BULK_REMOVE_TENANT = "00000000-0000-4000-8000-00000000c0de";
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");
    @DynamicPropertySource static void database(DynamicPropertyRegistry props) {
        // getJdbcUrl() already carries "?loggerLevel=OFF"; a second "?" left currentSchema unapplied (DRG-716).
        props.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=quote");
        props.add("spring.datasource.username", POSTGRES::getUsername);
        props.add("spring.datasource.password", POSTGRES::getPassword);
    }
    @SpringBootConfiguration @EnableAutoConfiguration @EnableJpaAuditing
    @EntityScan(basePackages="com.opencrm.quote")
    @EnableJpaRepositories(basePackages={"com.opencrm.quote.quote", "com.opencrm.quote.lineitem", "com.opencrm.quote.ramp"})
    @Import({QuoteLineItemController.class, RampScheduleController.class, QuoteController.class, GlobalExceptionHandler.class, QuoteLineConcurrencyAdvice.class})
    static class App {
        @Bean QuotePoolPricing poolPricing() { return mock(QuotePoolPricing.class); }
        @Bean RampPricingProperties rampProperties() { var p = new RampPricingProperties(); p.setEnabled(true); return p; }
        @Bean RampScheduleValidator validator() { return new RampScheduleValidator(); }
        @Bean RampEscalatorExpander expander() { return new RampEscalatorExpander(); }
        @Bean RampScheduleAttacher attacher(RampPricingProperties p, RampScheduleValidator v, RampEscalatorExpander e) { return new RampScheduleAttacher(p,v,e); }
        @Bean RampScheduleGuard guard(QuoteLineItemRepository l, QuoteRampStepRepository s, RampScheduleValidator v, RampPricingProperties p) {
            return new RampScheduleGuard(l,s,v,p,mock(ApprovalRoutingClient.class),mock(OutboxEventPublisher.class));
        }
        @Bean QuoteLineItemService lineService(QuoteLineItemRepository l, QuoteRepository q, RampScheduleAttacher a, RampScheduleGuard g,
                org.springframework.jdbc.core.JdbcTemplate jdbc) {
            return new QuoteLineItemService(l,q,a,g,new QuoteTermExtensionAuditWriter(jdbc,
                    new com.opencrm.security.CurrentActor("service:quote-service-it", false)), mock(OutboxEventPublisher.class));
        }
        @Bean com.opencrm.quote.client.PricingServiceClient pricing() { return mock(com.opencrm.quote.client.PricingServiceClient.class); }
        @Bean com.opencrm.quote.quote.QuoteContinuationService continuation() { return mock(com.opencrm.quote.quote.QuoteContinuationService.class); }
        @Bean com.opencrm.quote.approval.QuotePolicyEvaluation policyEvaluation() {
            return q -> new com.opencrm.quote.approval.QuotePolicyVerdict(true, "PASS", 1L, null);
        }

        @Bean QuoteService quotesService(QuoteRepository q, QuoteLineItemRepository l, com.opencrm.quote.client.PricingServiceClient p,
                RampScheduleGuard g, ObjectMapper mapper) {
            var qm=org.mapstruct.factory.Mappers.getMapper(QuoteMapper.class);
            var actor=mock(com.opencrm.security.CurrentActor.class);
            org.mockito.Mockito.when(actor.unverifiedCallersAllowed()).thenReturn(true);
            return new QuoteService(q,qm,mock(QuoteNumberGenerator.class),mock(com.opencrm.quote.event.QuoteEventPublisher.class),l,p,
                    mock(com.opencrm.quote.client.ProductServiceClient.class),mapper,mock(OutboxEventPublisher.class),actor,g);
        }
        @Bean RampScheduleQueryService rampService(QuoteRepository q, RampPricingProperties p, RampEscalatorExpander e, QuoteLineItemService l) { return new RampScheduleQueryService(q,p,e,l); }
        @Bean
        @Order(Ordered.LOWEST_PRECEDENCE)
        OncePerRequestFilter bulkRemoveTenantFilter() {
            return new OncePerRequestFilter() {
                @Override
                protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                        throws IOException, ServletException {
                    if (request.getRequestURI() == null || !request.getRequestURI().contains("/line-items/bulk-remove")) {
                        chain.doFilter(request, response);
                        return;
                    }
                    var previous = SecurityContextHolder.getContext();
                    var context = SecurityContextHolder.createEmptyContext();
                    Jwt jwt = Jwt.withTokenValue("bulk-remove-dev")
                            .header("alg", "none")
                            .subject("bulk-editor")
                            .claim("oid", "bulk-editor")
                            .claim("tid", BULK_REMOVE_TENANT)
                            .claim("scp", "access_as_user")
                            .issuedAt(Instant.now())
                            .expiresAt(Instant.now().plusSeconds(300))
                            .build();
                    context.setAuthentication(new JwtAuthenticationToken(jwt,
                            List.of(new SimpleGrantedAuthority("ROLE_CPQ_USER"))));
                    SecurityContextHolder.setContext(context);
                    try {
                        chain.doFilter(request, response);
                    } finally {
                        SecurityContextHolder.setContext(previous);
                    }
                }
            };
        }
    }
    @LocalServerPort int port;
    @Autowired QuoteRepository quotes;
    @Autowired QuoteLineItemService lineService;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager manager;
    @Autowired EntityManager em;
    @Autowired com.opencrm.quote.client.PricingServiceClient pricing;

    @Test void concurrentLineEditAndExtensionReturnOneSuccessAndOneConflict() throws Exception {
        var tx = new TransactionTemplate(manager);
        long[] ids=tx.execute(status -> {
            Quote q=quotes.saveAndFlush(Quote.builder().quoteNumber("HTTP-RACE").name("Race").customerExternalId("customer").currency("USD").durationInMonths(36).build());
            long line=lineService.addLineItem(q.getId(), lineRequest("40")).getId();
            em.flush();
            return new long[]{q.getId(),line};
        });
        Long version=tx.execute(status -> quotes.findById(ids[0]).orElseThrow().getVersion());
        jdbc.execute("create function quote.test_slow_ramp_write() returns trigger language plpgsql as $$ begin perform pg_advisory_xact_lock(750123); return new; end $$");
        jdbc.execute("create trigger test_slow_ramp_write before insert or update on quote.quote_ramp_steps for each row execute function quote.test_slow_ramp_write()");
        try {
            String edit=new ObjectMapper().writeValueAsString(lineRequest("41"));
            String extend=new ObjectMapper().writeValueAsString(Map.of("steps",List.of(step("40")),"durationInMonths",48,
                    "escalator",Map.of("startPrice",40,"mode","AMOUNT","amount",1,"everyMonths",12),
                    "lineItemId",ids[1],"expectedQuoteVersion",version));
            var client=HttpClient.newHttpClient(); var start=new CountDownLatch(1);
            var locked=new CountDownLatch(1); var release=new CountDownLatch(1);
            try (var pool=Executors.newFixedThreadPool(3)) {
                var blocker=pool.submit(() -> new TransactionTemplate(manager).executeWithoutResult(status -> {
                    jdbc.query("select pg_advisory_xact_lock(750123)", rs -> null);
                    locked.countDown();
                    try { if (!release.await(20,TimeUnit.SECONDS)) throw new IllegalStateException("timeout"); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException(e); }
                }));
                assertThat(locked.await(10,TimeUnit.SECONDS)).isTrue();
                var b=pool.submit(() -> send(client,start,"POST","/api/v1/quotes/"+ids[0]+"/ramp-schedule/extend",extend));
                start.countDown();
                long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
                while (System.nanoTime()<until && waitingRampUpdates()<1 && !b.isDone()) Thread.sleep(20);
                if (b.isDone()) System.out.println("extension completed before barrier " + b.get().statusCode() + " " + b.get().body());
                assertThat(waitingRampUpdates()).isGreaterThanOrEqualTo(1);
                var a=pool.submit(() -> send(client,start,"PUT","/api/v1/quotes/"+ids[0]+"/line-items/"+ids[1],edit));
                try {
                    until=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
                    while (System.nanoTime()<until && waitingLocks()<2) Thread.sleep(20);
                    assertThat(waitingLocks()).isGreaterThanOrEqualTo(2);
                } finally { release.countDown(); }
                blocker.get(10,TimeUnit.SECONDS);
                var editResponse=a.get(30,TimeUnit.SECONDS);
                var extendResponse=b.get(30,TimeUnit.SECONDS);
                assertThat(extendResponse.statusCode()).isEqualTo(200);
                assertThat(editResponse.statusCode()).isEqualTo(409);
                assertThat(editResponse.body()).contains("QUOTE_VERSION_CONFLICT");
            }
        } finally {
            jdbc.execute("drop trigger test_slow_ramp_write on quote.quote_ramp_steps");
            jdbc.execute("drop function quote.test_slow_ramp_write()");
        }
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void calculateVersusExtensionHasNoUnclassifiedFailure(boolean calculationFirst) throws Exception {
        var tx=new TransactionTemplate(manager);
        long[] ids=tx.execute(status -> {
            Quote q=quotes.saveAndFlush(Quote.builder().quoteNumber("HTTP-CALC-RACE-" + calculationFirst).name("Race").customerExternalId("customer").currency("USD").durationInMonths(36).build());
            long line=lineService.addLineItem(q.getId(),lineRequest("40")).getId(); em.flush(); return new long[]{q.getId(),line};
        });
        Long version=tx.execute(status -> quotes.findById(ids[0]).orElseThrow().getVersion());
        var period=com.opencrm.quote.client.PricedPeriodView.builder().sequence(1).startMonth(1).months(36).quantity(50)
                .netUnitPrice(new BigDecimal("40")).netMonthly(new BigDecimal("2000")).periodAmount(new BigDecimal("72000")).build();
        var line=com.opencrm.quote.client.PricingLineResultView.builder().productExternalId("seats").lineItemType("SAAS_SEAT_NAMED")
                .quantity(50).listPrice(new BigDecimal("50")).unitPrice(new BigDecimal("40")).finalPrice(new BigDecimal("2000"))
                .pricedPeriods(List.of(period)).metadata(Map.of("rampGovernanceEvaluated",true,"rampPolicyContext","test","authoritativeProductType","SAAS_SEAT_NAMED")).build();
        org.mockito.Mockito.when(pricing.executePricing(org.mockito.ArgumentMatchers.anyMap())).thenReturn(com.opencrm.common.dto.ApiResponse.success(
                com.opencrm.quote.client.PricingExecuteView.builder().success(true).lineResults(List.of(line)).build()));
        jdbc.execute("create function quote.test_block_calc_line() returns trigger language plpgsql as $$ begin perform pg_advisory_xact_lock(750124); return new; end $$");
        String blockedTable = calculationFirst ? "quote_line_items" : "quote_ramp_steps";
        jdbc.execute("create trigger test_block_calc_line before insert or update on quote." + blockedTable + " for each row execute function quote.test_block_calc_line()");
        var locked=new CountDownLatch(1); var release=new CountDownLatch(1); var start=new CountDownLatch(1);
        try (var pool=Executors.newFixedThreadPool(3)) {
            var blocker=pool.submit(() -> new TransactionTemplate(manager).executeWithoutResult(status -> {
                jdbc.query("select pg_advisory_xact_lock(750124)", rs -> null); locked.countDown();
                try { if (!release.await(25,TimeUnit.SECONDS)) throw new IllegalStateException("timeout"); }
                catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new IllegalStateException(ex); }
            }));
            assertThat(locked.await(10,TimeUnit.SECONDS)).isTrue(); var client=HttpClient.newHttpClient(); start.countDown();
            String extend=new ObjectMapper().writeValueAsString(Map.of("steps",List.of(step("40")),"durationInMonths",48,
                    "escalator",Map.of("startPrice",40,"mode","AMOUNT","amount",1,"everyMonths",12),
                    "lineItemId",ids[1],"expectedQuoteVersion",version));
            java.util.concurrent.Future<HttpResponse<String>> first = calculationFirst
                    ? pool.submit(() -> send(client,start,"POST","/api/v1/quotes/"+ids[0]+"/calculate","{}"))
                    : pool.submit(() -> send(client,start,"POST","/api/v1/quotes/"+ids[0]+"/ramp-schedule/extend",extend));
            long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
            while (System.nanoTime()<until && (calculationFirst ? waitingLineUpdates() : waitingRampUpdates())<1 && !first.isDone()) Thread.sleep(20);
            if(first.isDone()) System.out.println("FIRST EARLY " + first.get().statusCode() + " " + first.get().body());
            assertThat(calculationFirst ? waitingLineUpdates() : waitingRampUpdates()).isGreaterThanOrEqualTo(1);
            java.util.concurrent.Future<HttpResponse<String>> second = calculationFirst
                    ? pool.submit(() -> send(client,start,"POST","/api/v1/quotes/"+ids[0]+"/ramp-schedule/extend",extend))
                    : pool.submit(() -> send(client,start,"POST","/api/v1/quotes/"+ids[0]+"/calculate","{}"));
            try {
                until=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
                while (System.nanoTime()<until && waitingLocks()<2 && !second.isDone()) Thread.sleep(20);
                assertThat(waitingLocks()>=2 || second.isDone()).isTrue();
            } finally { release.countDown(); }
            blocker.get(10,TimeUnit.SECONDS);
            var winner=first.get(30,TimeUnit.SECONDS); var loser=second.get(30,TimeUnit.SECONDS);
            assertThat(winner.statusCode()).isEqualTo(200);
            assertThat(loser.statusCode()).isEqualTo(409);
            assertThat(loser.body()).contains("QUOTE_VERSION_CONFLICT");
        } finally {
            release.countDown(); jdbc.execute("drop trigger test_block_calc_line on quote." + blockedTable);
            jdbc.execute("drop function quote.test_block_calc_line()");
        }
    }
    @Test void calculateResponseVersionCanDriveNextExtension() throws Exception {
        var tx=new TransactionTemplate(manager);
        long[] ids=tx.execute(status -> {
            Quote q=quotes.saveAndFlush(Quote.builder().quoteNumber("HTTP-VERSION").name("Version").customerExternalId("customer").currency("USD").durationInMonths(36).build());
            long id=lineService.addLineItem(q.getId(),lineRequest("40")).getId(); em.flush(); return new long[]{q.getId(),id};
        });
        var period=com.opencrm.quote.client.PricedPeriodView.builder().sequence(1).startMonth(1).months(36).quantity(50)
                .netUnitPrice(new BigDecimal("40")).netMonthly(new BigDecimal("2000")).periodAmount(new BigDecimal("72000")).build();
        var line=com.opencrm.quote.client.PricingLineResultView.builder().productExternalId("seats").lineItemType("SAAS_SEAT_NAMED")
                .quantity(50).listPrice(new BigDecimal("50")).unitPrice(new BigDecimal("40")).finalPrice(new BigDecimal("2000"))
                .pricedPeriods(List.of(period)).metadata(Map.of("rampGovernanceEvaluated",true,"rampPolicyContext","test","authoritativeProductType","SAAS_SEAT_NAMED")).build();
        org.mockito.Mockito.when(pricing.executePricing(org.mockito.ArgumentMatchers.anyMap())).thenReturn(com.opencrm.common.dto.ApiResponse.success(
                com.opencrm.quote.client.PricingExecuteView.builder().success(true).lineResults(List.of(line)).build()));
        var open=new CountDownLatch(0); var client=HttpClient.newHttpClient();
        var response=send(client,open,"POST","/api/v1/quotes/"+ids[0]+"/calculate","{}");
        assertThat(response.statusCode()).isEqualTo(200);
        long returned=new ObjectMapper().readTree(response.body()).path("data").path("version").longValue();
        Long committed=tx.execute(status -> quotes.findById(ids[0]).orElseThrow().getVersion());
        assertThat(returned).isEqualTo(committed);
        String extend=new ObjectMapper().writeValueAsString(Map.of("steps",List.of(step("40")),"durationInMonths",48,
                "escalator",Map.of("startPrice",40,"mode","AMOUNT","amount",1,"everyMonths",12),
                "lineItemId",ids[1],"expectedQuoteVersion",returned));
        var extension=send(client,open,"POST","/api/v1/quotes/"+ids[0]+"/ramp-schedule/extend",extend);
        assertThat(extension.statusCode()).isEqualTo(200);
    }

    @Test void rejectedQuoteResponseVersionCanDriveNextExtension() throws Exception {
        var tx=new TransactionTemplate(manager);
        long[] ids=tx.execute(status -> {
            Quote q=quotes.saveAndFlush(Quote.builder().quoteNumber("HTTP-REJECT-VERSION").name("Version").customerExternalId("customer").currency("USD").durationInMonths(36).build());
            long id=lineService.addLineItem(q.getId(),lineRequest("40")).getId();
            q.setStatus(QuoteStatus.IN_REVIEW); em.flush(); return new long[]{q.getId(),id};
        });
        var open=new CountDownLatch(0); var client=HttpClient.newHttpClient();
        var response=send(client,open,"POST","/api/v1/quotes/"+ids[0]+"/reject?reason=fix","{}");
        assertThat(response.statusCode()).isEqualTo(200);
        long returned=new ObjectMapper().readTree(response.body()).path("data").path("version").longValue();
        Long committed=tx.execute(status -> quotes.findById(ids[0]).orElseThrow().getVersion());
        assertThat(returned).isEqualTo(committed);
        String extend=new ObjectMapper().writeValueAsString(Map.of("steps",List.of(step("40")),"durationInMonths",48,
                "escalator",Map.of("startPrice",40,"mode","AMOUNT","amount",1,"everyMonths",12),
                "lineItemId",ids[1],"expectedQuoteVersion",returned));
        assertThat(send(client,open,"POST","/api/v1/quotes/"+ids[0]+"/ramp-schedule/extend",extend).statusCode()).isEqualTo(200);
    }

    private long waitingLineUpdates() { return jdbc.queryForObject("select count(*) from pg_stat_activity where datname=current_database() and wait_event_type='Lock' and query ilike '%quote_line_items%'",Long.class); }

    private long waitingLocks() {
        return jdbc.queryForObject("select count(*) from pg_stat_activity where datname=current_database() and wait_event_type='Lock'",Long.class);
    }
    private long waitingRampUpdates() {
        return jdbc.queryForObject("select count(*) from pg_stat_activity where datname=current_database() and wait_event_type='Lock' and query ilike '%quote_ramp_steps%'",Long.class);
    }
    @Test
    void bulkRemoveDeletesThreeLinesAtomicallyAndRecalculatesOnce() throws Exception {
        BulkFixture fixture = bulkFixture("HTTP-BULK", QuoteStatus.DRAFT, "40");
        var selected = fixture.lineIds().subList(0, 3);
        assertThat(bulkRemove(fixture, selected, fixture.version()).statusCode()).isEqualTo(204);

        Quote persisted = quotes.findById(fixture.quoteId()).orElseThrow();
        assertThat(persisted.getVersion()).isEqualTo(fixture.version() + 1);
        assertThat(persisted.getTotalAmount()).isEqualByComparingTo("40");
        assertThat(lineService.getLineItems(fixture.quoteId())).extracting(QuoteLineItemDto::getId)
                .containsExactly(fixture.lineIds().getLast());
    }

    @Test
    void bulkRemoveRejectsStaleForeignOrNoneditableSelectionsBeforeChangingAnyLine() throws Exception {
        BulkFixture draft = bulkFixture("HTTP-BULK-VALIDATE", QuoteStatus.DRAFT, "40");
        BulkFixture other = bulkFixture("HTTP-BULK-FOREIGN", QuoteStatus.DRAFT, "40");
        BulkFixture sent = bulkFixture("HTTP-BULK-NONEDITABLE", QuoteStatus.SENT, "40");

        var stale = bulkRemove(draft, draft.lineIds(), draft.version() - 1);
        assertThat(stale.statusCode()).isEqualTo(409);
        assertThat(stale.body()).contains("QUOTE_VERSION_CONFLICT");
        var foreign = bulkRemove(draft, List.of(draft.lineIds().getFirst(), other.lineIds().getFirst()),
                draft.version());
        assertThat(foreign.statusCode()).isEqualTo(400);
        assertThat(foreign.body()).contains("LINE_ITEM_QUOTE_MISMATCH");
        var noneditable = bulkRemove(sent, sent.lineIds(), sent.version());
        assertThat(noneditable.statusCode()).isEqualTo(400);
        assertThat(noneditable.body()).contains("QUOTE_NOT_EDITABLE");
        var duplicate = bulkRemove(draft, List.of(draft.lineIds().getFirst(), draft.lineIds().getFirst()),
                draft.version());
        assertThat(duplicate.statusCode()).isEqualTo(400);

        for (BulkFixture unchanged : List.of(draft, other, sent)) {
            assertThat(quotes.findById(unchanged.quoteId()).orElseThrow().getVersion())
                    .isEqualTo(unchanged.version());
            assertThat(lineService.getLineItems(unchanged.quoteId())).extracting(QuoteLineItemDto::getId)
                    .containsExactlyInAnyOrderElementsOf(unchanged.lineIds());
        }
    }

    @Test
    void removingZeroPricedLinesStillAdvancesTheVersionExactlyOnce() throws Exception {
        BulkFixture fixture = bulkFixture("HTTP-BULK-ZERO", QuoteStatus.DRAFT, "0");
        assertThat(bulkRemove(fixture, fixture.lineIds(), fixture.version()).statusCode()).isEqualTo(204);
        Quote persisted = quotes.findById(fixture.quoteId()).orElseThrow();
        assertThat(persisted.getVersion()).isEqualTo(fixture.version() + 1);
        assertThat(persisted.getTotalAmount()).isEqualByComparingTo("0");
        assertThat(lineService.getLineItems(fixture.quoteId())).isEmpty();
    }

    @Test
    void bulkRemoveLosesToConcurrentLineEditWithoutRemovingAnything() throws Exception {
        BulkFixture fixture = bulkFixture("HTTP-BULK-RACE", QuoteStatus.DRAFT, "40");
        var lineWritten = new CountDownLatch(1);
        var releaseEdit = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var edit = pool.submit(() -> new TransactionTemplate(manager).executeWithoutResult(status -> {
                lineService.updateLineItem(fixture.quoteId(), fixture.lineIds().getLast(),
                        flatBulkLine(new BigDecimal("41"), 3));
                lineWritten.countDown();
                try {
                    if (!releaseEdit.await(15, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("bulk remove did not reach the edit lock");
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
            }));
            try {
                assertThat(lineWritten.await(10, TimeUnit.SECONDS)).isTrue();
                var bulk = pool.submit(() -> bulkRemove(fixture, fixture.lineIds().subList(0, 3), fixture.version()));
                long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
                while (System.nanoTime() < until && waitingLocks() == 0 && !bulk.isDone()) {
                    Thread.sleep(20);
                }
                assertThat(waitingLocks()).isGreaterThanOrEqualTo(1);
                releaseEdit.countDown();
                var result = bulk.get(15, TimeUnit.SECONDS);
                assertThat(result.statusCode()).isEqualTo(409);
                assertThat(result.body()).contains("QUOTE_VERSION_CONFLICT");
            } finally {
                releaseEdit.countDown();
                edit.get(15, TimeUnit.SECONDS);
            }
        }
        assertThat(lineService.getLineItems(fixture.quoteId())).extracting(QuoteLineItemDto::getId)
                .containsExactlyElementsOf(fixture.lineIds());
        assertThat(quotes.findById(fixture.quoteId()).orElseThrow().getTotalAmount())
                .isEqualByComparingTo("161");
    }

    private BulkFixture bulkFixture(String quoteNumber, QuoteStatus finalStatus, String price) {
        var transaction = new TransactionTemplate(manager);
        BulkFixture inserted = transaction.execute(status -> {
            Quote quote = quotes.saveAndFlush(Quote.builder().quoteNumber(quoteNumber).name("Bulk removal")
                    .customerExternalId("customer").currency("USD").durationInMonths(12)
                    .tenantId(BULK_REMOVE_TENANT).build());
            List<Long> ids = java.util.stream.IntStream.range(0, 4)
                    .mapToObj(i -> lineService.addLineItem(quote.getId(), flatBulkLine(new BigDecimal(price), i)).getId())
                    .toList();
            quote.setStatus(finalStatus);
            return new BulkFixture(quote.getId(), 0, ids);
        });
        long committedVersion = quotes.findById(inserted.quoteId()).orElseThrow().getVersion();
        return new BulkFixture(inserted.quoteId(), committedVersion, inserted.lineIds());
    }

    private HttpResponse<String> bulkRemove(BulkFixture fixture, List<Long> ids, long version) throws Exception {
        return send(HttpClient.newHttpClient(), new CountDownLatch(0), "POST",
                "/api/v1/quotes/" + fixture.quoteId() + "/line-items/bulk-remove",
                new ObjectMapper().writeValueAsString(Map.of("lineItemIds", ids, "expectedQuoteVersion", version)));
    }

    private static LineItemCreateRequest flatBulkLine(BigDecimal price, int sortOrder) {
        return LineItemCreateRequest.builder().productExternalId("99").productName("Catalog line")
                .quantity(1).listPrice(price).sortOrder(sortOrder).build();
    }

    private record BulkFixture(long quoteId, long version, List<Long> lineIds) {}

    private HttpResponse<String> send(HttpClient c, CountDownLatch start, String method, String path, String body) throws Exception {
        start.await(); var req=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).header("Content-Type","application/json")
                .method(method,HttpRequest.BodyPublishers.ofString(body)).build();
        return c.send(req,HttpResponse.BodyHandlers.ofString());
    }
    private static LineItemCreateRequest lineRequest(String price) {
        return LineItemCreateRequest.builder().productExternalId("seats").productName("Seats").productType("SAAS_SEAT_NAMED")
                .lineItemType("SAAS_SEAT_NAMED").quantity(50).listPrice(new BigDecimal("50")).billingFrequency("MONTHLY")
                .schedule(RampScheduleDto.builder().steps(List.of(step(price))).build()).build();
    }
    private static RampStepDto step(String price) { return RampStepDto.builder().sequence(1).startMonth(1).months(36).quantity(50)
            .priceBasis(RampPriceBasis.ABSOLUTE).unitPrice(new BigDecimal(price)).build(); }
}
