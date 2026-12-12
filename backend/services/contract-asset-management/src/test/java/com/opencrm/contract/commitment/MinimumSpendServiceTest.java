package com.opencrm.contract.commitment;

import com.opencrm.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.opencrm.contract.commitment.MinimumSpend.*;
import static com.opencrm.contract.commitment.MinimumSpendTest.*;
import static org.assertj.core.api.Assertions.*;

class MinimumSpendServiceTest {
    static final UUID TENANT = UUID.randomUUID();
    private final List<Settlement> rows = new ArrayList<>();
    private final CommitmentLedger ledger = new CommitmentLedger() {
        public void lock(UUID tenant, String agreement) {}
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

    static ClosePeriod input(String amount, int revision, UUID parent) {
        return new ClosePeriod(TERMS, revision, parent, List.of(usage(amount)),
                List.of(credit("grant", 1, 9000, END.plusYears(2), Treatment.PAYMENT)));
    }

    @Test
    void n4Ac3_duplicateCloseAndCorrectionPostOneDeltaEachWithFullEvidence() {
        var request = input("8700", 1, null);
        var first = service.close(TENANT, "actor", request);
        assertThat(service.close(TENANT, "retry", request)).isEqualTo(first);
        assertThat(rows).hasSize(1);
        assertThat(first.event().debitDelta()).isEqualByComparingTo("1300");
        assertThat(first.event().agreementVersion()).isEqualTo(4);
        assertThat(first.result().drawdowns().getFirst().remaining()).isEqualByComparingTo("300");
        assertThat(first.result().lines().getFirst().charge()).isEqualTo(usage("8700"));
        assertThatThrownBy(() -> service.close(TENANT, "actor", input("11200", 1, null)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.close(TENANT, "actor", input("11200", 2, UUID.randomUUID())))
                .isInstanceOf(BusinessException.class);
        var correction = input("11200", 2, first.id());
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
        var usage = input("8700.00", 1, null);
        var setup = new Charge("setup", "API", "SETUP", END, "USD", "rates", 3, usage("1000").tiers());
        var request = new ClosePeriod(TERMS, 1, null, List.of(setup, usage.charges().getFirst()), usage.newCredits());
        var settlement = service.close(TENANT, "actor", request);
        var restored = json.readValue(json.writeValueAsString(settlement), Settlement.class);
        assertThat(restored).isEqualTo(settlement);
        assertThat(restored.result().excluded()).isEqualByComparingTo("1000");
        assertThat(restored.event().debitDelta()).isEqualByComparingTo("1300");
        assertThat(restored.event().paymentDelta()).isEqualByComparingTo("8700");
        assertThat(service.close(TENANT, "retry", restored.input())).isEqualTo(settlement);
        assertThat(rows).hasSize(1);
    }

    @Test
    void n4Ac3_tenantScopedCloseAndReadAndDefaultOff() {
        var other = UUID.randomUUID();
        var request = input("8700", 1, null);
        assertThatThrownBy(() -> new MinimumSpendService(ledger, new CommitmentProperties(false))
                .close(TENANT, "actor", request)).isInstanceOf(BusinessException.class);
        assertThat(rows).isEmpty();
        var first = service.close(TENANT, "actor", request);
        assertThatThrownBy(() -> service.get(other, "A", START, 1)).isInstanceOf(BusinessException.class);
        assertThat(service.close(other, "actor", request).id()).isNotEqualTo(first.id());
        assertThat(service.get(TENANT, "A", START, 1)).isEqualTo(first);
    }

    @Test
    void n4Ac3_carryOnlyUnusedBalanceAndFreezePriorPeriod() {
        var first = service.close(TENANT, "actor", input("8700", 1, null));
        var next = new Agreement("A", 5, START.plusYears(1), END.plusYears(1), "USD", TERMS.rounding(),
                TERMS.minimum(), Billing.ARREARS, Carry.EXPIRE, TERMS.eligibleSkus(), TERMS.excludedFees());
        var line = new Charge("next", "API", "USAGE", next.start(), "USD", "rates", 4, usage("500").tiers());
        var request = new ClosePeriod(next, 1, null, List.of(line), List.of());
        assertThat(service.close(TENANT, "actor", request).result().payment()).isEqualByComparingTo("300");
        assertThatThrownBy(() -> service.close(TENANT, "actor", input("9000", 2, first.id())))
                .isInstanceOf(BusinessException.class);
    }
}
