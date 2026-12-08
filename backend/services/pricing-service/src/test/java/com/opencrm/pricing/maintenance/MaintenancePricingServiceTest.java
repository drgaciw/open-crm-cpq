package com.opencrm.pricing.maintenance;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.maintenance.MaintenancePricingDtos.FieldSource;
import com.opencrm.pricing.maintenance.MaintenancePricingDtos.MaintenanceBasis;
import com.opencrm.pricing.maintenance.MaintenancePricingDtos.MaintenancePricingRequest;
import com.opencrm.pricing.maintenance.MaintenancePricingDtos.MaintenancePricingResponse;
import com.opencrm.pricing.maintenance.MaintenancePricingDtos.PolicyRungInput;
import com.opencrm.pricing.maintenance.MaintenancePricingDtos.PrecedenceRung;
import com.opencrm.pricing.maintenance.MaintenancePricingDtos.ReinstatementPolicyInput;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("unit")
@DisplayName("DRG-571 MaintenancePricingService unit tests")
class MaintenancePricingServiceTest {

    private final MaintenancePricingService service = new MaintenancePricingService();

    @Test
    @DisplayName("resolves 5-rung precedence (CLAUSE -> LINE -> AGREEMENT -> ACCOUNT -> DEFAULT) regardless of input order")
    void resolvesFiveRungPrecedenceDeterministically() {
        List<PolicyRungInput> unorderedRungs = List.of(
                new PolicyRungInput(PrecedenceRung.DEFAULT, "def-1",
                        new BigDecimal("18"), new BigDecimal("2"), true,
                        new ReinstatementPolicyInput(false, null, null, 365)),
                new PolicyRungInput(PrecedenceRung.ACCOUNT, "acct-9",
                        new BigDecimal("19"), new BigDecimal("4"), true,
                        new ReinstatementPolicyInput(true, new BigDecimal("15"), 180, 365)),
                new PolicyRungInput(PrecedenceRung.AGREEMENT, "agr-4",
                        null, new BigDecimal("5"), false, null),
                new PolicyRungInput(PrecedenceRung.LINE, "line-2",
                        new BigDecimal("20"), null, null, null),
                new PolicyRungInput(PrecedenceRung.CLAUSE, "clause-7",
                        new BigDecimal("21"), null, null, null)
        );

        MaintenancePricingRequest req = new MaintenancePricingRequest(
                "USD",
                MaintenanceBasis.LICENCE_NET,
                new BigDecimal("2500.00"),
                new BigDecimal("64"),
                null,
                null,
                null,
                0,
                unorderedRungs
        );

        MaintenancePricingResponse resp = service.evaluate(req);
        Map<String, FieldSource> sources = resp.fieldSources().stream()
                .collect(Collectors.toMap(FieldSource::field, s -> s));

        assertThat(resp.maintenancePercent()).isEqualByComparingTo("21");
        assertThat(sources.get("maintenancePercent").winningRung()).isEqualTo(PrecedenceRung.CLAUSE);
        assertThat(sources.get("maintenancePercent").sourceId()).isEqualTo("clause-7");

        assertThat(resp.maintenanceUpliftPct()).isEqualByComparingTo("5");
        assertThat(sources.get("maintenanceUpliftPct").winningRung()).isEqualTo(PrecedenceRung.AGREEMENT);
        assertThat(sources.get("maintenanceUpliftPct").sourceId()).isEqualTo("agr-4");

        assertThat(resp.recalcOnLicenceChange()).isFalse();
        assertThat(sources.get("recalcOnLicenceChange").winningRung()).isEqualTo(PrecedenceRung.AGREEMENT);

        assertThat(resp.reinstatement().enabled()).isTrue();
        assertThat(sources.get("reinstatementPolicy").winningRung()).isEqualTo(PrecedenceRung.ACCOUNT);
        assertThat(sources.get("reinstatementPolicy").sourceId()).isEqualTo("acct-9");

        // 2500 * 64 * 0.21 = 33,600.00; 5% uplift -> 35,280.00
        assertThat(resp.unitMaintenanceAnnual()).isEqualByComparingTo("525.0000");
        assertThat(resp.baseMaintenanceAnnual()).isEqualByComparingTo("33600.00");
        assertThat(resp.upliftAmount()).isEqualByComparingTo("1680.00");
        assertThat(resp.renewedAnnual()).isEqualByComparingTo("35280.00");
        assertThat(resp.totalDue()).isEqualByComparingTo("35280.00");
    }

    @Test
    @DisplayName("fails closed with 422 MAINTENANCE_PERCENT_REQUIRED when maintenancePercent is absent (never invents 20%)")
    void failsClosedWhenMaintenancePercentAbsent() {
        MaintenancePricingRequest req = new MaintenancePricingRequest(
                "USD",
                MaintenanceBasis.LICENCE_NET,
                new BigDecimal("2500.00"),
                new BigDecimal("64"),
                null,
                null,
                null,
                0,
                List.of(new PolicyRungInput(PrecedenceRung.ACCOUNT, "acct-1",
                        null, new BigDecimal("5"), true, null))
        );

        assertThatThrownBy(() -> service.evaluate(req))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(MaintenancePricingService.MAINTENANCE_PERCENT_REQUIRED);
                });
    }

    @Test
    @DisplayName("recalcOnLicenceChange=true recomputes on newPerpetualQuantity and rejects disagreeing maintenanceQuantity")
    void recalcOnLicenceChangeAndQuantityMismatchRefusal() {
        List<PolicyRungInput> rungs = List.of(
                new PolicyRungInput(PrecedenceRung.AGREEMENT, "agr-1",
                        new BigDecimal("20"), null, null, null)
        );

        MaintenancePricingRequest trueUpReq = new MaintenancePricingRequest(
                "USD",
                MaintenanceBasis.LICENCE_NET,
                new BigDecimal("2500.00"),
                new BigDecimal("64"),
                new BigDecimal("80"),
                new BigDecimal("80"),
                null,
                0,
                rungs
        );

        MaintenancePricingResponse resp = service.evaluate(trueUpReq);
        assertThat(resp.recalcOnLicenceChange()).isTrue();
        assertThat(resp.linkedQuantity()).isEqualByComparingTo("80");
        assertThat(resp.unitMaintenanceAnnual()).isEqualByComparingTo("500.0000");
        assertThat(resp.baseMaintenanceAnnual()).isEqualByComparingTo("40000.00");
        assertThat(resp.totalDue()).isEqualByComparingTo("40000.00");

        MaintenancePricingRequest mismatchReq = new MaintenancePricingRequest(
                "USD",
                MaintenanceBasis.LICENCE_NET,
                new BigDecimal("2500.00"),
                new BigDecimal("64"),
                new BigDecimal("80"),
                new BigDecimal("64"),
                null,
                0,
                rungs
        );

        assertThatThrownBy(() -> service.evaluate(mismatchReq))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(MaintenancePricingService.MAINTENANCE_QUANTITY_MISMATCH);
                });
    }

    @Test
    @DisplayName("applies maintenance-specific upliftPct on renewal (separate from licence uplift)")
    void appliesMaintenanceUpliftPctOnRenewal() {
        MaintenancePricingRequest renewalReq = new MaintenancePricingRequest(
                "USD",
                MaintenanceBasis.LICENCE_NET,
                new BigDecimal("2500.00"),
                new BigDecimal("80"),
                null,
                null,
                new BigDecimal("40000.00"),
                0,
                List.of(new PolicyRungInput(PrecedenceRung.LINE, "line-maint-1",
                        new BigDecimal("20"), new BigDecimal("5"), true, null))
        );

        MaintenancePricingResponse resp = service.evaluate(renewalReq);
        assertThat(resp.priorMaintenanceAnnual()).isEqualByComparingTo("40000.00");
        assertThat(resp.maintenanceUpliftPct()).isEqualByComparingTo("5");
        assertThat(resp.upliftAmount()).isEqualByComparingTo("2000.00");
        assertThat(resp.renewedAnnual()).isEqualByComparingTo("42000.00");
        assertThat(resp.totalDue()).isEqualByComparingTo("42000.00");
    }

    @Test
    @DisplayName("lapsed reinstatement defaults OFF (422 REINSTATEMENT_NOT_ENABLED) and computes cleanly when opted in")
    void lapsedReinstatementDefaultOffVsOptIn() {
        MaintenancePricingRequest defaultOffLapsed = new MaintenancePricingRequest(
                "USD",
                MaintenanceBasis.LICENCE_NET,
                new BigDecimal("2500.00"),
                new BigDecimal("80"),
                null,
                null,
                new BigDecimal("40000.00"),
                73,
                List.of(new PolicyRungInput(PrecedenceRung.AGREEMENT, "agr-1",
                        new BigDecimal("20"), new BigDecimal("5"), true, null))
        );

        assertThatThrownBy(() -> service.evaluate(defaultOffLapsed))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(MaintenancePricingService.REINSTATEMENT_NOT_ENABLED);
                });

        // Opt-in enabled but missing explicit feePct fails closed (no invented fee)
        MaintenancePricingRequest missingFeeReq = new MaintenancePricingRequest(
                "USD",
                MaintenanceBasis.LICENCE_NET,
                new BigDecimal("2500.00"),
                new BigDecimal("80"),
                null,
                null,
                new BigDecimal("40000.00"),
                73,
                List.of(new PolicyRungInput(PrecedenceRung.AGREEMENT, "agr-1",
                        new BigDecimal("20"), new BigDecimal("5"), true,
                        new ReinstatementPolicyInput(true, null, 180, 365)))
        );

        assertThatThrownBy(() -> service.evaluate(missingFeeReq))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(MaintenancePricingService.REINSTATEMENT_PARAMETERS_REQUIRED);
                });

        // Opt-in with explicit parameters: 40,000 * 73/365 = 8,000.00; 10% fee = 800.00; total reinstatement = 8,800.00
        MaintenancePricingRequest optInReq = new MaintenancePricingRequest(
                "USD",
                MaintenanceBasis.LICENCE_NET,
                new BigDecimal("2500.00"),
                new BigDecimal("80"),
                null,
                null,
                new BigDecimal("40000.00"),
                73,
                List.of(new PolicyRungInput(PrecedenceRung.AGREEMENT, "agr-1",
                        new BigDecimal("20"), new BigDecimal("5"), true,
                        new ReinstatementPolicyInput(true, new BigDecimal("10"), 180, 365)))
        );

        MaintenancePricingResponse resp = service.evaluate(optInReq);
        assertThat(resp.reinstatement().enabled()).isTrue();
        assertThat(resp.reinstatement().backMaintenanceAmount()).isEqualByComparingTo("8000.00");
        assertThat(resp.reinstatement().reinstatementFeeAmount()).isEqualByComparingTo("800.00");
        assertThat(resp.reinstatement().totalReinstatementAmount()).isEqualByComparingTo("8800.00");
        assertThat(resp.renewedAnnual()).isEqualByComparingTo("42000.00");
        assertThat(resp.totalDue()).isEqualByComparingTo("50800.00");

        // Lapse beyond maxLapseDays fails closed
        MaintenancePricingRequest exceededLapseReq = new MaintenancePricingRequest(
                "USD",
                MaintenanceBasis.LICENCE_NET,
                new BigDecimal("2500.00"),
                new BigDecimal("80"),
                null,
                null,
                new BigDecimal("40000.00"),
                181,
                List.of(new PolicyRungInput(PrecedenceRung.AGREEMENT, "agr-1",
                        new BigDecimal("20"), new BigDecimal("5"), true,
                        new ReinstatementPolicyInput(true, new BigDecimal("10"), 180, 365)))
        );
        assertThatThrownBy(() -> service.evaluate(exceededLapseReq))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(MaintenancePricingService.REINSTATEMENT_LAPSE_EXCEEDED);
                });
    }

    @Test
    @DisplayName("emits byte-for-byte deterministic SHA-256 traceDigest and rejects duplicate precedence rungs")
    void traceDigestIsDeterministicAndRejectsDuplicateRungs() {
        PolicyRungInput account = new PolicyRungInput(PrecedenceRung.ACCOUNT, "acct-1",
                new BigDecimal("18"), new BigDecimal("3"), true, null);
        PolicyRungInput clause = new PolicyRungInput(PrecedenceRung.CLAUSE, "clause-1",
                new BigDecimal("20"), null, null, null);

        MaintenancePricingRequest reqA = new MaintenancePricingRequest(
                "USD", MaintenanceBasis.LICENCE_NET, new BigDecimal("2500"), new BigDecimal("64"),
                null, null, null, 0, List.of(account, clause));
        MaintenancePricingRequest reqB = new MaintenancePricingRequest(
                "USD", MaintenanceBasis.LICENCE_NET, new BigDecimal("2500.00"), new BigDecimal("64.0"),
                null, null, null, 0, List.of(clause, account));

        MaintenancePricingResponse respA = service.evaluate(reqA);
        MaintenancePricingResponse respB = service.evaluate(reqB);

        assertThat(respA.traceDigest()).startsWith("sha256:").hasSize(71);
        assertThat(respA.traceDigest()).isEqualTo(respB.traceDigest());

        MaintenancePricingRequest reqDifferent = new MaintenancePricingRequest(
                "USD", MaintenanceBasis.LICENCE_NET, new BigDecimal("2501"), new BigDecimal("64"),
                null, null, null, 0, List.of(account, clause));
        assertThat(service.evaluate(reqDifferent).traceDigest()).isNotEqualTo(respA.traceDigest());

        MaintenancePricingRequest duplicateRungs = new MaintenancePricingRequest(
                "USD", MaintenanceBasis.LICENCE_NET, new BigDecimal("2500"), new BigDecimal("64"),
                null, null, null, 0, List.of(clause, clause));
        assertThatThrownBy(() -> service.evaluate(duplicateRungs))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(MaintenancePricingService.DUPLICATE_PRECEDENCE_RUNG));
    }
}
