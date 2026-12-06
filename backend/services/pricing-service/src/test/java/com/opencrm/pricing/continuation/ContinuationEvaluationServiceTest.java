package com.opencrm.pricing.continuation;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.ruleset.RuleSet;
import com.opencrm.pricing.ruleset.RuleSetRepository;
import com.opencrm.pricing.ruleset.RuleSetStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("ContinuationEvaluationService")
class ContinuationEvaluationServiceTest {

    private final RuleSetRepository repository = mock(RuleSetRepository.class);
    private final ContinuationEvaluationService service = new ContinuationEvaluationService(repository, Clock.systemUTC());

    private static RuleSet set(String uuid, int version, LocalDate expires) {
        return RuleSet.builder().name(uuid).status(RuleSetStatus.ACTIVE).ruleSetVersion(version)
                .effectiveDate(LocalDate.now().minusDays(30)).expirationDate(expires).uuid(uuid).build();
    }

    private void active(RuleSet... sets) {
        when(repository.findByStatusAndEffectiveDateLessThanEqualAndDeletedFalse(any(), any()))
                .thenReturn(List.of(sets));
    }

    private static ContinuationEvaluateRequest.Line line(String ref, String action, String semantics, String start,
                                                         String delta, String end) {
        return new ContinuationEvaluateRequest.Line(ref, action, semantics, start, delta, end,
                "RETAIN_CONTRACTED", "DAILY", "2026-11-01", "2027-10-31", "sku-seat");
    }

    private static ContinuationEvaluateRequest request(ContinuationEvaluateRequest.Line... lines) {
        return new ContinuationEvaluateRequest("USD", null, null, null, List.of(lines));
    }

    private static ContinuationEvaluateRequest.Line ok(String ref) {
        return line(ref, "UPDATE", "DELTA", "10.0000", "5.0000", "15.0000");
    }

    private static void assertCode(Throwable error, String code) {
        assertThat(error).isInstanceOf(BusinessException.class);
        assertThat(((BusinessException) error).getErrorCode()).isEqualTo(code);
    }

    @Test
    @DisplayName("one distinct decision id per line, one trace id, the single policy's id and version, UNBOUND and no amount")
    void identityPerLine() {
        active(set("rs-1", 7, null));
        ContinuationEvaluateResponse out = service.evaluate(request(ok("a"), line("b", "ADD", "ABSOLUTE", "0", "2", "2")));
        assertThat(out.policyId()).isEqualTo("rs-1");
        assertThat(out.policyVersion()).isEqualTo("7");
        assertThat(out.lines()).extracting(ContinuationEvaluateResponse.Line::policyDecisionId).doesNotHaveDuplicates();
        assertThat(out.lines()).allSatisfy(l -> {
            assertThat(l.traceId()).isEqualTo(out.traceId());
            assertThat(l.procedureStatus()).isEqualTo("UNBOUND");
            assertThat(l.inputsDigest()).hasSize(64);
        });
    }

    private static Clock fixedAt(String instant, ZoneId zone) {
        return Clock.fixed(Instant.parse(instant), zone);
    }

    @Test
    @DisplayName("DRG-983: an absent policyAsOf is today's UTC date, even when the server zone is already on the next day")
    void absentPolicyAsOfDefaultsToTodayUtc() {
        // 2026-12-06T23:30Z is already 2026-12-07 in Auckland; the default must still be the UTC date.
        ContinuationEvaluationService utc = new ContinuationEvaluationService(repository,
                fixedAt("2026-12-06T23:30:00Z", ZoneId.of("Pacific/Auckland")));
        active(set("rs-1", 1, null));
        utc.evaluate(request(ok("a")));
        verify(repository).findByStatusAndEffectiveDateLessThanEqualAndDeletedFalse(any(), eq(LocalDate.of(2026, 12, 6)));
    }

    @Test
    @DisplayName("DRG-983: an explicit policyAsOf wins over the clock")
    void explicitPolicyAsOfWins() {
        ContinuationEvaluationService utc = new ContinuationEvaluationService(repository,
                fixedAt("2026-12-06T10:00:00Z", ZoneOffset.UTC));
        active(RuleSet.builder().name("rs-1").status(RuleSetStatus.ACTIVE).ruleSetVersion(1)
                .effectiveDate(LocalDate.of(2026, 1, 1)).uuid("rs-1").build());
        utc.evaluate(new ContinuationEvaluateRequest("USD", "2026-03-15", null, null, List.of(ok("a"))));
        verify(repository).findByStatusAndEffectiveDateLessThanEqualAndDeletedFalse(any(), eq(LocalDate.of(2026, 3, 15)));
    }

    @Test
    @DisplayName("DRG-983: an absent policyAsOf uses the clock, so a set expiring the day before the clock date is excluded")
    void defaultDateDrivesEligibility() {
        ContinuationEvaluationService later = new ContinuationEvaluationService(repository,
                fixedAt("2026-12-06T10:00:00Z", ZoneOffset.UTC));
        active(set("lapsed", 1, LocalDate.of(2026, 12, 5)), set("current", 2, LocalDate.of(2026, 12, 6)));
        assertThat(later.evaluate(request(ok("a"))).policyId()).isEqualTo("current");
    }

    @Test
    @DisplayName("DRG-983: UTC boundary, 23:59:59.999Z is that day and 00:00:00Z is the next day")
    void utcBoundary() {
        active(RuleSet.builder().name("rs-1").status(RuleSetStatus.ACTIVE).ruleSetVersion(1)
                .effectiveDate(LocalDate.of(2026, 1, 1)).uuid("rs-1").build());
        new ContinuationEvaluationService(repository,
                fixedAt("2026-12-06T23:59:59.999Z", ZoneId.of("America/Los_Angeles"))).evaluate(request(ok("a")));
        verify(repository).findByStatusAndEffectiveDateLessThanEqualAndDeletedFalse(any(), eq(LocalDate.of(2026, 12, 6)));
        new ContinuationEvaluationService(repository,
                fixedAt("2026-12-07T00:00:00Z", ZoneId.of("America/Los_Angeles"))).evaluate(request(ok("a")));
        verify(repository).findByStatusAndEffectiveDateLessThanEqualAndDeletedFalse(any(), eq(LocalDate.of(2026, 12, 7)));
    }

    @Test
    @DisplayName("DRG-983: the same request against the same rule-set data selects the same policy every time")
    void sameRequestSamePolicy() {
        // The service takes no tenant, so this says nothing about tenant isolation; the HTTP-layer behaviour for a
        // role-holding caller with any tid is pinned in ContinuationEvaluateRoleSecurityTest.
        active(set("rs-1", 1, null));
        assertThat(service.evaluate(request(ok("a"))).policyId()).isEqualTo("rs-1");
        assertThat(service.evaluate(request(ok("a"))).policyId()).isEqualTo("rs-1");
    }

    @Test
    @DisplayName("an expired active set is excluded before the ambiguity check")
    void expiredSetIsExcluded() {
        active(set("old", 1, LocalDate.now().minusDays(1)), set("current", 2, null));
        assertThat(service.evaluate(request(ok("a"))).policyId()).isEqualTo("current");
    }

    @Test
    @DisplayName("two eligible sets and no pin is POLICY_SELECTION_AMBIGUOUS, not get(0)")
    void ambiguous() {
        active(set("one", 1, null), set("two", 1, null));
        assertThatThrownBy(() -> service.evaluate(request(ok("a")))).satisfies(e -> assertCode(e, "POLICY_SELECTION_AMBIGUOUS"));
    }

    @Test
    @DisplayName("no eligible set is POLICY_NOT_FOUND")
    void none() {
        active();
        assertThatThrownBy(() -> service.evaluate(request(ok("a")))).satisfies(e -> assertCode(e, "POLICY_NOT_FOUND"));
    }

    @Test
    @DisplayName("a pin is honoured even when other sets are active; a wrong version or expired pin is refused")
    void pins() {
        RuleSet pinned = set("one", 3, null);
        when(repository.findByUuidAndDeletedFalse("one")).thenReturn(Optional.of(pinned));
        ContinuationEvaluateRequest pin = new ContinuationEvaluateRequest("USD", null, "one", "3", List.of(ok("a")));
        assertThat(service.evaluate(pin).policyVersion()).isEqualTo("3");
        ContinuationEvaluateRequest wrong = new ContinuationEvaluateRequest("USD", null, "one", "4", List.of(ok("a")));
        assertThatThrownBy(() -> service.evaluate(wrong)).satisfies(e -> assertCode(e, "POLICY_NOT_FOUND"));
        when(repository.findByUuidAndDeletedFalse("gone")).thenReturn(Optional.of(set("gone", 1, LocalDate.now().minusDays(1))));
        ContinuationEvaluateRequest expired = new ContinuationEvaluateRequest("USD", null, "gone", "1", List.of(ok("a")));
        assertThatThrownBy(() -> service.evaluate(expired)).satisfies(e -> assertCode(e, "POLICY_NOT_FOUND"));
        ContinuationEvaluateRequest half = new ContinuationEvaluateRequest("USD", null, "one", null, List.of(ok("a")));
        assertThatThrownBy(() -> service.evaluate(half)).satisfies(e -> assertCode(e, "VALIDATION_REJECTED"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"SWAP", "UPGRADE", "DOWNGRADE"})
    @DisplayName("Swap, Upgrade and Downgrade are ACTION_NOT_SUPPORTED_IN_SLICE")
    void notInSlice(String action) {
        active(set("rs", 1, null));
        assertThatThrownBy(() -> service.evaluate(request(line("a", action, "DELTA", "1", "1", "2"))))
                .satisfies(e -> assertCode(e, "ACTION_NOT_SUPPORTED_IN_SLICE"));
    }

    @Test
    @DisplayName("Remove to zero is accepted; delta arithmetic, negatives, duplicate refs and bad input are refused")
    void validation() {
        active(set("rs", 1, null));
        assertThat(service.evaluate(request(line("a", "REMOVE", "ABSOLUTE", "4", "-4", "0"))).lines()).hasSize(1);
        assertThatThrownBy(() -> service.evaluate(request(line("a", "UPDATE", "DELTA", "10", "5", "14"))))
                .satisfies(e -> assertCode(e, "VALIDATION_REJECTED"));
        assertThatThrownBy(() -> service.evaluate(request(line("a", "UPDATE", "ABSOLUTE", "10", "5", "-1"))))
                .satisfies(e -> assertCode(e, "VALIDATION_REJECTED"));
        assertThatThrownBy(() -> service.evaluate(request(ok("a"), ok("a")))).satisfies(e -> assertCode(e, "VALIDATION_REJECTED"));
        assertThatThrownBy(() -> service.evaluate(request(line("a", "BUY", "DELTA", "1", "1", "2"))))
                .satisfies(e -> assertCode(e, "VALIDATION_REJECTED"));
        assertThatThrownBy(() -> service.evaluate(request(line("a", "ADD", "SOMETIMES", "0", "1", "1"))))
                .satisfies(e -> assertCode(e, "VALIDATION_REJECTED"));
        assertThatThrownBy(() -> service.evaluate(request(line("a", "ADD", "ABSOLUTE", "x", "1", "1"))))
                .satisfies(e -> assertCode(e, "VALIDATION_REJECTED"));
        assertThatThrownBy(() -> service.evaluate(new ContinuationEvaluateRequest("usd", null, null, null, List.of(ok("a")))))
                .satisfies(e -> assertCode(e, "VALIDATION_REJECTED"));
        ContinuationEvaluateRequest.Line backwards = new ContinuationEvaluateRequest.Line("a", "ADD", "ABSOLUTE", "0", "1",
                "1", "RETAIN_CONTRACTED", "DAILY", "2026-11-01", "2026-10-01", "sku");
        assertThatThrownBy(() -> service.evaluate(request(backwards))).satisfies(e -> assertCode(e, "VALIDATION_REJECTED"));
    }
}
