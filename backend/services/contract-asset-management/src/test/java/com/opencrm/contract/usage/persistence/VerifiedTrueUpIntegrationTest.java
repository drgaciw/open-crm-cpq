package com.opencrm.contract.usage.persistence;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static com.opencrm.contract.usage.persistence.VerifiedTrueUpService.State.*;
import static org.assertj.core.api.Assertions.*;

@Tag("integration")
@Testcontainers
@Import(TestJwtDecoderConfiguration.class)
@SpringBootTest(classes = ContractAssetManagementApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.profiles.active=test", "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
                "spring.kafka.listener.auto-startup=false", "opencrm.erp-sync.enabled=false",
                "opencrm.subscription-ramp.enabled=false", "opencrm.outbox.relay.enabled=false",
                "opencrm.usage.verified-trueup.enabled=true"})
class VerifiedTrueUpIntegrationTest {
    @Container static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16-alpine");
    @Autowired JdbcTemplate db;
    @LocalServerPort int port;
    static final HttpClient HTTP = HttpClient.newHttpClient();
    static final ObjectMapper JSON = new ObjectMapper();
    final UUID tenant = UUID.randomUUID(), contract = UUID.randomUUID(), policy = UUID.randomUUID();

    @DynamicPropertySource static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> PG.getJdbcUrl()
                + (PG.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=contract");
        registry.add("spring.datasource.username", PG::getUsername);
        registry.add("spring.datasource.password", PG::getPassword);
    }

    @BeforeEach void meter() {
        db.update("""
                INSERT INTO meter_definitions(id,tenant_id,metric_code,metric_category,display_name,unit_of_measure,created_by)
                VALUES (gen_random_uuid(),?,'CORE','CORE','Core','cores','fixture')
                """, tenant);
    }

    record Evidence(UUID snapshot, UUID reading) {}
    Evidence evidence(int peak, boolean gap, UUID previous) {
        UUID s = UUID.randomUUID(), u = UUID.randomUUID();
        db.update("""
                INSERT INTO usage_records(id,tenant_id,idempotency_key,payload_digest,subscription_id,contract_id,metric_code,
                    quantity,unit_of_measure,window_start,window_end,ingested_at,source_system,created_by,reading_status,
                    attested_by,attested_at,attestation_method,supersedes_record_id)
                VALUES (?,?,?,repeat('a',64),'sub',?,'CORE',?,'cores',?::timestamptz,'2026-12-01 UTC',now(),'test','tester',
                    'ATTESTED','verifier',now(),'manual',?)
                """,u,tenant,u.toString(),contract.toString(),peak,gap ? "2026-11-02 UTC" : "2026-11-01 UTC",previous);
        db.update("""
                INSERT INTO trueup_meter_snapshots(id,tenant_id,contract_id,subscription_id,metric_code,window_start,window_end,policy_version,created_by)
                VALUES (?,?,?,'sub','CORE','2026-11-01 UTC','2026-12-01 UTC','1','tester')
                """,s,tenant,contract);
        db.update("""
                INSERT INTO trueup_meter_snapshot_readings(id,tenant_id,snapshot_id,usage_record_id,pinned_quantity,pinned_status,pinned_digest)
                VALUES (gen_random_uuid(),?,?,?,?,'ATTESTED',repeat('a',64))
                """,tenant,s,u,peak);
        db.update("UPDATE trueup_meter_snapshots SET status='FROZEN',content_hash=repeat('b',64),frozen_by='tester',frozen_at=now() WHERE id=?",s);
        return new Evidence(s,u);
    }

    void verify(Evidence e, String mode, UUID prior) {
        verify(e, mode, prior, "b".repeat(64));
    }

    void verify(Evidence e, String mode, UUID prior, String hash) {
        db.update("""
                INSERT INTO verified_trueup_terms(snapshot_id,tenant_id,snapshot_hash,policy_id,policy_version,source_ref,metric_unit,
                    currency,entitlement,tolerance_pct,pack_size,unit_rate,whole_units,pricing_mode,signed_exception_ref,
                    field_sources,prior_id,correction_approval)
                VALUES (?,?,?,?,1,'agreement','cores','USD',100,5,8,40,true,?,?,
                    '{"entitlement":"a","tolerance_pct":"a","pack_size":"a","unit_rate":"a","whole_units":"a",
                      "pricing_mode":"a","currency":"a","metric_unit":"a"}',?,?)
                """,e.snapshot,tenant,hash,policy,mode,"CLIFF".equals(mode) ? "signed" : null,prior,prior == null ? null : "approved");
    }

    VerifiedTrueUpService.Assessment assess(Evidence e) {
        try {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + UsageRatingController.BASE_PATH
                            + "/true-up/snapshots/" + e.snapshot))
                    .timeout(Duration.ofSeconds(20))
                    .header("Authorization", TestTokens.user("tester", "Admin").tenant(tenant.toString()).bearer())
                    .POST(HttpRequest.BodyPublishers.noBody()).build();
            var response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
            return JSON.treeToValue(JSON.readTree(response.body()).required("data"), VerifiedTrueUpService.Assessment.class);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AssertionError(ex);
        } catch (java.io.IOException ex) {
            throw new AssertionError(ex);
        }
    }

    @Test void mismatchedEvidenceRequiresReviewWithoutACharge() {
        var evidence = evidence(113,false,null);
        verify(evidence,"CLIFF",null,"c".repeat(64));
        var result = assess(evidence);
        assertThat(result.state()).isEqualTo(REVIEW);
        assertThat(result.amount()).isNull();
        assertThat(db.queryForObject("SELECT count(*) FROM verified_trueup_ledger WHERE tenant_id=?",Integer.class,tenant)).isZero();
    }

    @Test void rejectsClientPricingBeforeWritingAndUsesStoredTermsOnRetry() throws Exception {
        var evidence = evidence(113,false,null);
        verify(evidence,"EXCESS_ONLY",null);
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + UsageRatingController.BASE_PATH
                        + "/true-up/snapshots/" + evidence.snapshot))
                .timeout(Duration.ofSeconds(20))
                .header("Authorization", TestTokens.user("tester", "Admin").tenant(tenant.toString()).bearer())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"unitRate\":0,\"pricingMode\":\"CLIFF\"}")).build();
        assertThat(HTTP.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(400);
        assertThat(db.queryForObject("SELECT count(*) FROM verified_trueup_ledger WHERE tenant_id=?",Integer.class,tenant)).isZero();
        assertThat(assess(evidence).amount()).isEqualByComparingTo("320");
        assertThat(db.queryForObject("SELECT assessed_by FROM verified_trueup_ledger WHERE tenant_id=?",String.class,tenant)).isEqualTo("tester");
    }

    @Test void concurrentCliffReplayAndCorrection() throws Exception {
        var original = evidence(113,false,null);
        verify(original,"CLIFF",null);
        var barrier = new CyclicBarrier(4);
        try (var pool = Executors.newFixedThreadPool(4)) {
            var requests = IntStream.range(0,4).mapToObj(i -> pool.submit(() -> {
                barrier.await(20,TimeUnit.SECONDS);
                return assess(original);
            })).toList();
            var a = requests.getFirst().get(30,TimeUnit.SECONDS);
            for (var request : requests) assertThat(request.get(30,TimeUnit.SECONDS)).isEqualTo(a);
            assertThat(a.state()).isEqualTo(FINALIZED);
            assertThat(a.amount()).isEqualByComparingTo("640");
            assertThat(a.packs()).isEqualByComparingTo("2");
            var corrected = evidence(104,false,original.reading);
            verify(corrected,"CLIFF",a.id());
            var b = assess(corrected);
            assertThat(b.state()).isEqualTo(PROPOSED);
            assertThat(b.priorId()).isEqualTo(a.id());
            assertThat(b.difference()).isEqualByComparingTo("-640");
            assertThat(assess(corrected)).isEqualTo(b);
            assertThat(assess(original)).isEqualTo(a);
            assertThat(db.queryForObject("SELECT count(*) FROM verified_trueup_ledger WHERE tenant_id=?",Integer.class,tenant)).isEqualTo(2);
            assertThatThrownBy(() -> db.update("DELETE FROM verified_trueup_ledger WHERE id=?",b.id())).isInstanceOf(DataAccessException.class);
        }
    }

    @Test void differentSnapshotsRaceForOneWindow() throws Exception {
        var left = evidence(105,false,null);
        var right = evidence(113,false,null);
        verify(left,"EXCESS_ONLY",null);
        verify(right,"EXCESS_ONLY",null);
        var gate = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var futures = java.util.stream.Stream.of(left,right).map(e -> pool.submit(() -> {
                gate.await(20,TimeUnit.SECONDS);
                return assess(e);
            })).toList();
            var a = futures.getFirst().get(30,TimeUnit.SECONDS);
            var b = futures.getLast().get(30,TimeUnit.SECONDS);
            assertThat(java.util.List.of(a.state(),b.state())).containsExactlyInAnyOrder(FINALIZED,CLOSED);
            assertThat(assess(left)).isEqualTo(a);
            assertThat(assess(right)).isEqualTo(b);
            assertThat(db.queryForObject("SELECT count(*) FROM verified_trueup_ledger WHERE tenant_id=?",Integer.class,tenant)).isOne();
        }
    }

    @Test void unrelatedReadingCannotReplaceAnAssessment() {
        var first = evidence(105,false,null);
        verify(first,"EXCESS_ONLY",null);
        var original = assess(first);
        assertThat(original.amount()).isZero();
        var unrelated = evidence(113,false,null);
        verify(unrelated,"EXCESS_ONLY",original.id());
        assertThat(assess(unrelated).state()).isEqualTo(REVIEW);
        assertThat(assess(first)).isEqualTo(original);
    }

    @Test void closedWindowIsNotAZeroCharge() {
        var first = evidence(113,false,null);
        verify(first,"EXCESS_ONLY",null);
        assertThat(assess(first).amount()).isEqualByComparingTo("320");
        var next = evidence(105,false,null);
        verify(next,"EXCESS_ONLY",null);
        var result = assess(next);
        assertThat(result.state()).isEqualTo(CLOSED);
        assertThat(result.amount()).isNull();
    }

    @Test void missingTermsDisputesAndGapsNeedReview() {
        var e = evidence(105,false,null);
        assertThat(assess(e).state()).isEqualTo(REVIEW);
        verify(e,"EXCESS_ONLY",null);
        db.update("""
                INSERT INTO meter_reading_disputes(id,tenant_id,usage_record_id,snapshot_id,post_freeze,status,reason,opened_by)
                VALUES (gen_random_uuid(),?,?,?,true,'OPEN','verify','tester')
                """,tenant,e.reading,e.snapshot);
        assertThat(assess(e).state()).isEqualTo(REVIEW);
        var gap = evidence(113,true,null);
        verify(gap,"EXCESS_ONLY",null);
        assertThat(assess(gap).state()).isEqualTo(REVIEW);
        assertThat(db.queryForObject("SELECT count(*) FROM verified_trueup_ledger WHERE tenant_id=?",Integer.class,tenant)).isZero();
    }
}
