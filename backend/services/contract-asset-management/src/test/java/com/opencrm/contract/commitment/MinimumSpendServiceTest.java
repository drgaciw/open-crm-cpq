package com.opencrm.contract.commitment;

import com.opencrm.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static com.opencrm.contract.commitment.MinimumSpend.*;
import static com.opencrm.contract.commitment.MinimumSpendTest.*;
import static org.assertj.core.api.Assertions.*;

class MinimumSpendServiceTest {
    static final UUID TENANT = UUID.randomUUID();
    static final RecordedAgreement RECORDED = new RecordedAgreement(TERMS,
            List.of(credit("grant", 1, 9000, END.plusYears(2), Treatment.PAYMENT)),
            Map.of("invoice-1", List.of(usage("8700")), "invoice-2", List.of(usage("11200")),
                    "invoice-3", List.of(usage("11000"))));
    private final Map<UUID, List<RecordedAgreement>> agreements = new HashMap<>(Map.of(TENANT, List.of(RECORDED)));
    private final List<Settlement> rows = new ArrayList<>();
    private final CommitmentLedger ledger = new CommitmentLedger() {
        public void lock(UUID tenant, String agreement) {}
        public Optional<RecordedAgreement> recorded(UUID tenant, String id, int version, LocalDate start) {
            return agreements.getOrDefault(tenant, List.of()).stream().filter(record -> {
                var terms = record.agreement();
                return terms.id().equals(id) && terms.version() == version && terms.start().equals(start);
            }).findFirst();
        }
        public Optional<Settlement> latest(UUID tenant, String agreement) {
            return rows.reversed().stream().filter(s -> s.tenant().equals(tenant)
                    && s.input().agreement().id().equals(agreement)).findFirst();
        }
        public Optional<Settlement> find(UUID tenant, String agreement, LocalDate start, int revision) {
            return rows.stream().filter(s -> s.tenant().equals(tenant) && s.input().agreement().id().equals(agreement)
                    && s.input().agreement().start().equals(start) && s.input().revision() == revision).findFirst();
        }
        public void append(Settlement row) { rows.add(row); }
    };
    private final MinimumSpendService service = new MinimumSpendService(ledger, new CommitmentProperties(true));

    @Test
    void closeResolvesRecordedTermsGrantsAndTierAmountsFromIdentifiersAlone() {
        var request = JsonMapper.builder().build().readValue("""
                {"agreementId":"A","agreementVersion":4,"periodStart":"2026-01-01",
                 "revision":1,"supersedes":null,"billedEvidenceRef":"invoice-1"}
                """, ClosePeriod.class);
        var settlement = service.close(TENANT, "actor", request);
        assertThat(settlement.input().agreement()).isEqualTo(TERMS);
        assertThat(settlement.input().billedEvidenceRef()).isEqualTo("invoice-1");
        assertThat(settlement.result().eligibleBilled()).isEqualByComparingTo("8700");
        assertThat(settlement.result().payment()).isEqualByComparingTo("8700");
        assertThat(settlement.result().due()).isEqualByComparingTo("1300");
        assertThat(settlement.result().carryForward()).singleElement()
                .satisfies(c -> assertThat(c.amount()).isEqualByComparingTo("300"));
    }

    @Test
    void samePeriodVersionsResolveTheirOwnTermsAndCannotBeSwappedOnCorrection() {
        var otherTerms = new Agreement("A", 5, START, END, "USD", TERMS.rounding(), TERMS.minimum(),
                Billing.ARREARS, Carry.EXPIRE, List.of("OTHER"), List.of());
        var other = new RecordedAgreement(otherTerms, List.of(), Map.of("invoice-1", List.of(usage("500"))));
        agreements.put(TENANT, List.of(RECORDED, other));
        var first = service.close(TENANT, "actor", new ClosePeriod("A", 5, START, 1, null, "invoice-1"));
        assertThat(first.input().agreement()).isEqualTo(otherTerms);
        assertThat(first.result().excluded()).isEqualByComparingTo("500");
        assertThat(first.result().due()).isEqualByComparingTo("10000");
        assertThatThrownBy(() -> service.close(TENANT, "actor", input("invoice-1", 2, first.id())))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(rows).containsExactly(first);
    }

    @Test
    void unknownTenantAgreementVersionPeriodOrEvidenceCannotCreateASettlement() {
        for (var request : List.of(new ClosePeriod("X", 4, START, 1, null, "invoice-1"),
                new ClosePeriod("A", 5, START, 1, null, "invoice-1"),
                new ClosePeriod("A", 4, START.plusMonths(1), 1, null, "invoice-1"),
                input("missing", 1, null))) {
            assertThatThrownBy(() -> service.close(TENANT, "actor", request))
                    .isInstanceOfSatisfying(BusinessException.class,
                            e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
        }
        assertThatThrownBy(() -> service.close(UUID.randomUUID(), "actor", input("invoice-1", 1, null)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThat(rows).isEmpty();
    }

    static ClosePeriod input(String reference, int revision, UUID parent) {
        return new ClosePeriod(TERMS.id(), TERMS.version(), START, revision, parent, reference);
    }

    @Test
    void n4Ac3_duplicateCloseAndCorrectionPostOneDeltaEachWithFullEvidence() {
        var request = input("invoice-1", 1, null);
        var first = service.close(TENANT, "actor", request);
        assertThat(service.close(TENANT, "retry", request)).isEqualTo(first);
        assertThat(rows).hasSize(1);
        assertThat(first.event().debitDelta()).isEqualByComparingTo("1300");
        assertThat(first.event().agreementVersion()).isEqualTo(4);
        assertThat(first.result().drawdowns().getFirst().remaining()).isEqualByComparingTo("300");
        assertThat(first.result().lines().getFirst().charge()).isEqualTo(usage("8700"));
        assertThatThrownBy(() -> service.close(TENANT, "actor", input("invoice-2", 1, null)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.close(TENANT, "actor", input("invoice-2", 2, UUID.randomUUID())))
                .isInstanceOf(BusinessException.class);
        var correction = input("invoice-2", 2, first.id());
        var revised = service.close(TENANT, "actor", correction);
        assertThat(revised.event().supersedes()).isEqualTo(first.id());
        assertThat(revised.event().debitDelta()).isEqualByComparingTo("-1300");
        assertThat(revised.event().paymentDelta()).isEqualByComparingTo("300");
        assertThat(revised.result().due()).isZero();
        assertThat(service.close(TENANT, "retry", correction)).isEqualTo(revised);
        assertThat(service.close(TENANT, "retry", request)).isEqualTo(first);
        assertThat(rows).hasSize(2);
    }

    @Test
    void t28_storedEvidenceReplaysExclusionsWithoutConsumingCreditAgain() {
        var json = JsonMapper.builder().build();
        var setup = new Charge("setup", "API", "SETUP", END, "USD", "rates", 3, usage("1000").tiers());
        var recorded = new RecordedAgreement(TERMS, RECORDED.newCredits(),
                Map.of("with-setup", List.of(setup, usage("8700.00"))));
        agreements.put(TENANT, List.of(json.readValue(json.writeValueAsString(recorded), RecordedAgreement.class)));
        var request = input("with-setup", 1, null);
        var settlement = service.close(TENANT, "actor", request);
        var restored = json.readValue(json.writeValueAsString(settlement), Settlement.class);
        assertThat(restored).isEqualTo(settlement);
        assertThat(restored.result().excluded()).isEqualByComparingTo("1000");
        assertThat(restored.event().debitDelta()).isEqualByComparingTo("1300");
        assertThat(restored.event().paymentDelta()).isEqualByComparingTo("8700");
        assertThat(service.close(TENANT, "retry", request)).isEqualTo(restored);
        assertThat(rows).hasSize(1);
    }

    @Test
    void n4Ac3_tenantScopedCloseAndReadAndDefaultOff() {
        var other = UUID.randomUUID();
        var request = input("invoice-1", 1, null);
        assertThatThrownBy(() -> new MinimumSpendService(ledger, new CommitmentProperties(false))
                .close(TENANT, "actor", request)).isInstanceOf(BusinessException.class);
        assertThat(rows).isEmpty();
        var first = service.close(TENANT, "actor", request);
        assertThatThrownBy(() -> service.get(other, "A", START, 1)).isInstanceOf(BusinessException.class);
        agreements.put(other, List.of(new RecordedAgreement(terms(Billing.PREPAID, Carry.EXPIRE, "USD"),
                List.of(), RECORDED.billedEvidence())));
        var otherClose = service.close(other, "actor", request);
        assertThat(otherClose.id()).isNotEqualTo(first.id());
        assertThat(otherClose.result().due()).isZero();
        assertThat(otherClose.result().payment()).isZero();
        assertThat(service.get(TENANT, "A", START, 1)).isEqualTo(first);
    }

    @Test
    void n4Ac3_carryOnlyUnusedBalanceAndFreezePriorPeriod() {
        var first = service.close(TENANT, "actor", input("invoice-1", 1, null));
        var next = new Agreement("A", 5, START.plusYears(1), END.plusYears(1), "USD", TERMS.rounding(),
                TERMS.minimum(), Billing.ARREARS, Carry.EXPIRE, TERMS.eligibleSkus(), TERMS.excludedFees());
        var line = new Charge("next", "API", "USAGE", next.start(), "USD", "rates", 4, usage("500").tiers());
        agreements.put(TENANT, List.of(RECORDED, new RecordedAgreement(next, List.of(), Map.of("next", List.of(line)))));
        var request = new ClosePeriod(next.id(), next.version(), next.start(), 1, null, "next");
        assertThat(service.close(TENANT, "actor", request).result().payment()).isEqualByComparingTo("300");
        assertThatThrownBy(() -> service.close(TENANT, "actor", input("invoice-2", 2, first.id())))
                .isInstanceOf(BusinessException.class);
    }
}
