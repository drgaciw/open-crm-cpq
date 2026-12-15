package com.opencrm.pricing.maintenance;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.currency.CurrencyRounding;
import com.opencrm.pricing.maintenance.MaintenancePricingDtos.FieldSource;
import com.opencrm.pricing.maintenance.MaintenancePricingDtos.MaintenanceBasis;
import com.opencrm.pricing.maintenance.MaintenancePricingDtos.MaintenancePricingRequest;
import com.opencrm.pricing.maintenance.MaintenancePricingDtos.MaintenancePricingResponse;
import com.opencrm.pricing.maintenance.MaintenancePricingDtos.PerpetualLicenceProvenance;
import com.opencrm.pricing.maintenance.MaintenancePricingDtos.PolicyRungInput;
import com.opencrm.pricing.maintenance.MaintenancePricingDtos.PrecedenceRung;
import com.opencrm.pricing.maintenance.MaintenancePricingDtos.ReinstatementBreakdown;
import com.opencrm.pricing.maintenance.MaintenancePricingDtos.ReinstatementPolicyInput;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

/**
 * DRG-571 deterministic maintenance pricing evaluator.
 *
 * <p>Resolves maintenance policy fields strictly across the 5-rung precedence stack
 * ({@code CLAUSE -> LINE -> AGREEMENT -> ACCOUNT -> DEFAULT}), computes {@code LICENCE_NET}
 * maintenance without ever inventing a 20% default or reading legacy {@code perpetual-maintenance.drl},
 * enforces linked perpetual quantity consistency when {@code recalcOnLicenceChange=true}, applies
 * maintenance-specific {@code maintenanceUpliftPct}, keeps lapsed reinstatement default-OFF, and
 * emits a canonical SHA-256 {@code traceDigest}.</p>
 */
@Service
public class MaintenancePricingService {

    public static final String MAINTENANCE_PERCENT_REQUIRED = "MAINTENANCE_PERCENT_REQUIRED";
    public static final String MAINTENANCE_QUANTITY_MISMATCH = "MAINTENANCE_QUANTITY_MISMATCH";
    public static final String REINSTATEMENT_NOT_ENABLED = "REINSTATEMENT_NOT_ENABLED";
    public static final String REINSTATEMENT_PARAMETERS_REQUIRED = "REINSTATEMENT_PARAMETERS_REQUIRED";
    public static final String REINSTATEMENT_LAPSE_EXCEEDED = "REINSTATEMENT_LAPSE_EXCEEDED";
    public static final String DUPLICATE_PRECEDENCE_RUNG = "DUPLICATE_PRECEDENCE_RUNG";
    public static final String INVALID_MAINTENANCE_INPUT = "INVALID_MAINTENANCE_INPUT";

    private static final BigDecimal ONE_HUNDRED = new BigDecimal("100");
    private static final int DEFAULT_DAYS_IN_YEAR = 365;
    private static final String BUILT_IN_DEFAULT_SOURCE = "built-in-default";

    private final CurrencyRounding currencyRounding;

    public MaintenancePricingService() {
        this(new CurrencyRounding(RoundingMode.HALF_UP));
    }

    public MaintenancePricingService(CurrencyRounding currencyRounding) {
        this.currencyRounding = currencyRounding != null
                ? currencyRounding
                : new CurrencyRounding(RoundingMode.HALF_UP);
    }

    @Autowired
    MaintenancePricingService(ObjectProvider<CurrencyRounding> currencyRoundingProvider) {
        this(currencyRoundingProvider == null ? null : currencyRoundingProvider.getIfAvailable());
    }

    public MaintenancePricingResponse evaluate(MaintenancePricingRequest request) {
        if (request == null) {
            throw unprocessable("Maintenance pricing request is required", INVALID_MAINTENANCE_INPUT);
        }
        String currencyCode = validateCurrency(request.currencyCode());
        MaintenanceBasis basis = request.basis() == null ? MaintenanceBasis.LICENCE_NET : request.basis();

        BigDecimal licenceNetUnitPrice = request.licenceNetUnitPrice();
        if (licenceNetUnitPrice == null || licenceNetUnitPrice.signum() < 0) {
            throw unprocessable("licenceNetUnitPrice must be >= 0", INVALID_MAINTENANCE_INPUT);
        }
        BigDecimal linkedPerpetualQty = request.linkedPerpetualQuantity();
        if (linkedPerpetualQty == null || linkedPerpetualQty.signum() <= 0) {
            throw unprocessable("linkedPerpetualQuantity must be > 0", INVALID_MAINTENANCE_INPUT);
        }
        BigDecimal newPerpetualQty = request.newPerpetualQuantity();
        if (newPerpetualQty != null && newPerpetualQty.signum() <= 0) {
            throw unprocessable("newPerpetualQuantity must be > 0 when supplied", INVALID_MAINTENANCE_INPUT);
        }
        BigDecimal explicitMaintenanceQty = request.maintenanceQuantity();
        if (explicitMaintenanceQty != null && explicitMaintenanceQty.signum() <= 0) {
            throw unprocessable("maintenanceQuantity must be > 0 when supplied", INVALID_MAINTENANCE_INPUT);
        }
        BigDecimal priorAnnual = request.priorMaintenanceAnnual();
        if (priorAnnual != null && priorAnnual.signum() < 0) {
            throw unprocessable("priorMaintenanceAnnual must be >= 0 when supplied", INVALID_MAINTENANCE_INPUT);
        }
        int lapsedDays = request.lapsedDays() == null ? 0 : request.lapsedDays();
        if (lapsedDays < 0) {
            throw unprocessable("lapsedDays must be >= 0", INVALID_MAINTENANCE_INPUT);
        }
        Integer forwardRemainingDays = request.forwardRemainingDays();
        int prorationDaysInYear = request.prorationDaysInYear() == null
                ? DEFAULT_DAYS_IN_YEAR : request.prorationDaysInYear();
        if (forwardRemainingDays != null) {
            if (prorationDaysInYear < 360 || prorationDaysInYear > 366) {
                throw unprocessable("prorationDaysInYear must be between 360 and 366", INVALID_MAINTENANCE_INPUT);
            }
            if (forwardRemainingDays < 0 || forwardRemainingDays > prorationDaysInYear) {
                throw unprocessable("forwardRemainingDays must be between 0 and " + prorationDaysInYear,
                        INVALID_MAINTENANCE_INPUT);
            }
        }
        BigDecimal rawArrears = request.arrearsAmount();
        if (rawArrears != null && rawArrears.signum() < 0) {
            throw unprocessable("arrearsAmount must be >= 0 when supplied", INVALID_MAINTENANCE_INPUT);
        }
        BigDecimal arrearsAmount = rawArrears == null
                ? money(BigDecimal.ZERO, currencyCode) : money(rawArrears, currencyCode);
        PerpetualLicenceProvenance provenance = request.perpetualProvenance();

        List<PolicyRungInput> orderedRungs = normalizeAndSortRungs(request.rungs());

        // 1. Resolve maintenancePercent (FAIL CLOSED: never invent 20%)
        Resolved<BigDecimal> resolvedPercent = resolveField(orderedRungs, policyRungInput -> policyRungInput.maintenancePercent());
        if (resolvedPercent == null) {
            throw unprocessable(
                    "Explicit maintenancePercent is required across precedence rungs; no default percent is invented",
                    MAINTENANCE_PERCENT_REQUIRED);
        }
        BigDecimal maintenancePercent = resolvedPercent.value();
        if (maintenancePercent.signum() <= 0 || maintenancePercent.compareTo(ONE_HUNDRED) > 0) {
            throw unprocessable("maintenancePercent must be > 0 and <= 100", INVALID_MAINTENANCE_INPUT);
        }

        // 2. Resolve maintenanceUpliftPct (default 0, separate from licence uplift)
        Resolved<BigDecimal> resolvedUplift = resolveField(orderedRungs, policyRungInput -> policyRungInput.maintenanceUpliftPct());
        BigDecimal maintenanceUpliftPct;
        FieldSource upliftSource;
        if (resolvedUplift != null) {
            maintenanceUpliftPct = resolvedUplift.value();
            if (maintenanceUpliftPct.signum() < 0 || maintenanceUpliftPct.compareTo(ONE_HUNDRED) > 0) {
                throw unprocessable("maintenanceUpliftPct must be >= 0 and <= 100", INVALID_MAINTENANCE_INPUT);
            }
            upliftSource = new FieldSource("maintenanceUpliftPct", resolvedUplift.rung(),
                    resolvedUplift.sourceId(), maintenanceUpliftPct.stripTrailingZeros().toPlainString());
        } else {
            maintenanceUpliftPct = BigDecimal.ZERO;
            upliftSource = new FieldSource("maintenanceUpliftPct", PrecedenceRung.DEFAULT,
                    BUILT_IN_DEFAULT_SOURCE, "0");
        }

        // 3. Resolve recalcOnLicenceChange (default true)
        Resolved<Boolean> resolvedRecalc = resolveField(orderedRungs, policyRungInput -> policyRungInput.recalcOnLicenceChange());
        boolean recalcOnLicenceChange;
        FieldSource recalcSource;
        if (resolvedRecalc != null) {
            recalcOnLicenceChange = resolvedRecalc.value();
            recalcSource = new FieldSource("recalcOnLicenceChange", resolvedRecalc.rung(),
                    resolvedRecalc.sourceId(), Boolean.toString(recalcOnLicenceChange));
        } else {
            recalcOnLicenceChange = true;
            recalcSource = new FieldSource("recalcOnLicenceChange", PrecedenceRung.DEFAULT,
                    BUILT_IN_DEFAULT_SOURCE, "true");
        }

        // 4. Resolve reinstatementPolicy (default OFF)
        Resolved<ReinstatementPolicyInput> resolvedReinstatement =
                resolveField(orderedRungs, policyRungInput -> policyRungInput.reinstatementPolicy());
        boolean reinstatementEnabled;
        BigDecimal reinstatementFeePct = null;
        Integer maxLapseDays = null;
        int daysInYear = DEFAULT_DAYS_IN_YEAR;
        FieldSource reinstatementSource;
        if (resolvedReinstatement != null) {
            ReinstatementPolicyInput policy = resolvedReinstatement.value();
            reinstatementEnabled = Boolean.TRUE.equals(policy.enabled());
            reinstatementFeePct = policy.feePct();
            maxLapseDays = policy.maxLapseDays();
            if (policy.daysInYear() != null) {
                daysInYear = policy.daysInYear();
            }
            reinstatementSource = new FieldSource("reinstatementPolicy", resolvedReinstatement.rung(),
                    resolvedReinstatement.sourceId(),
                    "enabled=" + reinstatementEnabled
                            + ",feePct=" + formatDecimal(reinstatementFeePct)
                            + ",maxLapseDays=" + (maxLapseDays == null ? "none" : maxLapseDays)
                            + ",daysInYear=" + daysInYear);
        } else {
            reinstatementEnabled = false;
            reinstatementSource = new FieldSource("reinstatementPolicy", PrecedenceRung.DEFAULT,
                    BUILT_IN_DEFAULT_SOURCE, "enabled=false");
        }

        FieldSource percentSource = new FieldSource("maintenancePercent", resolvedPercent.rung(),
                resolvedPercent.sourceId(), maintenancePercent.stripTrailingZeros().toPlainString());
        List<FieldSource> fieldSources = List.of(percentSource, upliftSource, recalcSource, reinstatementSource);

        // 5. Quantity consistency & base annual maintenance
        BigDecimal effectiveLinkedQty = (recalcOnLicenceChange && newPerpetualQty != null)
                ? newPerpetualQty
                : linkedPerpetualQty;
        if (recalcOnLicenceChange && explicitMaintenanceQty != null
                && explicitMaintenanceQty.compareTo(effectiveLinkedQty) != 0) {
            throw unprocessable(
                    "maintenanceQuantity (" + explicitMaintenanceQty.toPlainString()
                            + ") must equal linked perpetual quantity (" + effectiveLinkedQty.toPlainString()
                            + ") when recalcOnLicenceChange is true",
                    MAINTENANCE_QUANTITY_MISMATCH);
        }

        BigDecimal rateFraction = maintenancePercent.divide(ONE_HUNDRED, MathContext.DECIMAL128);
        BigDecimal unitMaintenanceAnnual = licenceNetUnitPrice.multiply(rateFraction, MathContext.DECIMAL128)
                .setScale(4, RoundingMode.HALF_UP);
        BigDecimal baseMaintenanceAnnual = money(licenceNetUnitPrice
                .multiply(effectiveLinkedQty, MathContext.DECIMAL128)
                .multiply(rateFraction, MathContext.DECIMAL128), currencyCode);

        // 6. Renewal / uplift calculation
        BigDecimal upliftBase = priorAnnual != null ? money(priorAnnual, currencyCode) : baseMaintenanceAnnual;
        BigDecimal upliftMultiplier = BigDecimal.ONE.add(
                maintenanceUpliftPct.divide(ONE_HUNDRED, MathContext.DECIMAL128), MathContext.DECIMAL128);
        BigDecimal renewedAnnual = money(upliftBase.multiply(upliftMultiplier, MathContext.DECIMAL128), currencyCode);
        BigDecimal upliftAmount = money(renewedAnnual.subtract(upliftBase), currencyCode);

        // 7. Lapsed reinstatement (default OFF; fail closed when lapsedDays > 0)
        ReinstatementBreakdown reinstatement = computeReinstatement(
                reinstatementEnabled, lapsedDays, reinstatementFeePct, maxLapseDays, daysInYear,
                upliftBase, currencyCode);

        // 8. Mid-term forward proration & separated charge breakdown (DRG-571 T20)
        BigDecimal deltaQuantity = (recalcOnLicenceChange && newPerpetualQty != null)
                ? newPerpetualQty.subtract(linkedPerpetualQty)
                : BigDecimal.ZERO;
        BigDecimal deltaAnnualMaintenance = money(licenceNetUnitPrice
                .multiply(deltaQuantity, MathContext.DECIMAL128)
                .multiply(rateFraction, MathContext.DECIMAL128), currencyCode);
        BigDecimal forwardMaintenanceAmount;
        if (forwardRemainingDays != null) {
            BigDecimal prorationBasis = deltaQuantity.signum() > 0
                    ? licenceNetUnitPrice.multiply(deltaQuantity, MathContext.DECIMAL128)
                            .multiply(rateFraction, MathContext.DECIMAL128)
                    : renewedAnnual;
            forwardMaintenanceAmount = money(prorationBasis
                    .multiply(BigDecimal.valueOf(forwardRemainingDays), MathContext.DECIMAL128)
                    .divide(BigDecimal.valueOf(prorationDaysInYear), MathContext.DECIMAL128), currencyCode);
        } else {
            forwardMaintenanceAmount = renewedAnnual;
        }
        BigDecimal reinstatementFeeAmount = reinstatement.reinstatementFeeAmount();

        BigDecimal totalDue = money(forwardMaintenanceAmount
                .add(arrearsAmount)
                .add(reinstatement.totalReinstatementAmount()), currencyCode);

        String traceDigest = computeDigest(
                currencyCode, basis, licenceNetUnitPrice, linkedPerpetualQty, newPerpetualQty,
                explicitMaintenanceQty, priorAnnual, lapsedDays, orderedRungs, fieldSources,
                effectiveLinkedQty, unitMaintenanceAnnual, baseMaintenanceAnnual,
                upliftAmount, renewedAnnual, reinstatement, totalDue,
                forwardRemainingDays, prorationDaysInYear, forwardMaintenanceAmount, arrearsAmount, provenance);

        return new MaintenancePricingResponse(
                currencyCode,
                basis,
                maintenancePercent,
                maintenanceUpliftPct,
                recalcOnLicenceChange,
                effectiveLinkedQty,
                money(licenceNetUnitPrice, currencyCode),
                unitMaintenanceAnnual,
                baseMaintenanceAnnual,
                priorAnnual == null ? null : money(priorAnnual, currencyCode),
                upliftAmount,
                renewedAnnual,
                reinstatement,
                totalDue,
                fieldSources,
                traceDigest,
                deltaQuantity,
                deltaAnnualMaintenance,
                forwardMaintenanceAmount,
                arrearsAmount,
                reinstatementFeeAmount,
                provenance
        );
    }

    private ReinstatementBreakdown computeReinstatement(
            boolean enabled,
            int lapsedDays,
            BigDecimal feePct,
            Integer maxLapseDays,
            int daysInYear,
            BigDecimal annualBasis,
            String currencyCode) {
        if (daysInYear < 360 || daysInYear > 366) {
            throw unprocessable("reinstatement daysInYear must be between 360 and 366", INVALID_MAINTENANCE_INPUT);
        }
        if (maxLapseDays != null && maxLapseDays <= 0) {
            throw unprocessable("reinstatement maxLapseDays must be > 0 when supplied", INVALID_MAINTENANCE_INPUT);
        }
        if (lapsedDays == 0) {
            BigDecimal zero = money(BigDecimal.ZERO, currencyCode);
            return new ReinstatementBreakdown(
                    enabled, 0, feePct, maxLapseDays, daysInYear, zero, zero, zero);
        }
        if (!enabled) {
            throw unprocessable(
                    "Lapsed reinstatement is disabled by policy (lapsedDays=" + lapsedDays + ")",
                    REINSTATEMENT_NOT_ENABLED);
        }
        if (feePct == null || feePct.signum() < 0 || feePct.compareTo(ONE_HUNDRED) > 0) {
            throw unprocessable(
                    "Explicit reinstatement feePct (0..100) is required when lapsed reinstatement is enabled",
                    REINSTATEMENT_PARAMETERS_REQUIRED);
        }
        if (maxLapseDays != null && lapsedDays > maxLapseDays) {
            throw unprocessable(
                    "lapsedDays (" + lapsedDays + ") exceeds maxLapseDays (" + maxLapseDays + ")",
                    REINSTATEMENT_LAPSE_EXCEEDED);
        }
        BigDecimal backMaintenance = money(annualBasis
                .multiply(BigDecimal.valueOf(lapsedDays), MathContext.DECIMAL128)
                .divide(BigDecimal.valueOf(daysInYear), MathContext.DECIMAL128), currencyCode);
        BigDecimal reinstatementFee = money(backMaintenance
                .multiply(feePct, MathContext.DECIMAL128)
                .divide(ONE_HUNDRED, MathContext.DECIMAL128), currencyCode);
        BigDecimal totalReinstatement = money(backMaintenance.add(reinstatementFee), currencyCode);
        return new ReinstatementBreakdown(
                true, lapsedDays, feePct, maxLapseDays, daysInYear,
                backMaintenance, reinstatementFee, totalReinstatement);
    }

    private List<PolicyRungInput> normalizeAndSortRungs(List<PolicyRungInput> rungs) {
        if (rungs == null || rungs.isEmpty()) {
            return List.of();
        }
        Set<PrecedenceRung> seen = EnumSet.noneOf(PrecedenceRung.class);
        for (PolicyRungInput rung : rungs) {
            if (rung == null || rung.rung() == null) {
                throw unprocessable("Precedence rung entry and rung level must not be null", INVALID_MAINTENANCE_INPUT);
            }
            if (!seen.add(rung.rung())) {
                throw unprocessable("Duplicate precedence rung: " + rung.rung(), DUPLICATE_PRECEDENCE_RUNG);
            }
        }
        return rungs.stream()
                .sorted(Comparator.comparingInt(r -> r.rung().ordinal()))
                .toList();
    }

    private <T> Resolved<T> resolveField(
            List<PolicyRungInput> orderedRungs,
            java.util.function.Function<PolicyRungInput, T> extractor) {
        for (PolicyRungInput rung : orderedRungs) {
            T val = extractor.apply(rung);
            if (val != null) {
                String sourceId = (rung.sourceId() == null || rung.sourceId().isBlank())
                        ? rung.rung().name().toLowerCase(java.util.Locale.ROOT)
                        : rung.sourceId().trim();
                return new Resolved<>(val, rung.rung(), sourceId);
            }
        }
        return null;
    }

    private static String validateCurrency(String currencyCode) {
        if (currencyCode == null || !currencyCode.trim().matches("^[A-Z]{3}$")) {
            throw unprocessable("currencyCode must be three upper-case letters", INVALID_MAINTENANCE_INPUT);
        }
        String normalized = currencyCode.trim();
        try {
            CurrencyRounding.fractionDigitsOf(normalized);
        } catch (IllegalArgumentException ex) {
            throw unprocessable(ex.getMessage(), INVALID_MAINTENANCE_INPUT);
        }
        return normalized;
    }

    private BigDecimal money(BigDecimal value, String currencyCode) {
        return currencyRounding.round(value, currencyCode);
    }

    private static String formatDecimal(BigDecimal value) {
        return value == null ? "null" : value.stripTrailingZeros().toPlainString();
    }

    private static BusinessException unprocessable(String message, String errorCode) {
        return new BusinessException(message, HttpStatus.UNPROCESSABLE_CONTENT, errorCode);
    }

    private static String computeDigest(
            String currencyCode,
            MaintenanceBasis basis,
            BigDecimal licenceNetUnitPrice,
            BigDecimal linkedPerpetualQty,
            BigDecimal newPerpetualQty,
            BigDecimal explicitMaintenanceQty,
            BigDecimal priorAnnual,
            int lapsedDays,
            List<PolicyRungInput> orderedRungs,
            List<FieldSource> fieldSources,
            BigDecimal effectiveLinkedQty,
            BigDecimal unitMaintenanceAnnual,
            BigDecimal baseMaintenanceAnnual,
            BigDecimal upliftAmount,
            BigDecimal renewedAnnual,
            ReinstatementBreakdown reinstatement,
            BigDecimal totalDue,
            Integer forwardRemainingDays,
            int prorationDaysInYear,
            BigDecimal forwardMaintenanceAmount,
            BigDecimal arrearsAmount,
            PerpetualLicenceProvenance provenance) {
        StringBuilder sb = new StringBuilder(512);
        sb.append("v1|maintenance")
                .append("|ccy=").append(currencyCode)
                .append("|basis=").append(basis.name())
                .append("|unitNet=").append(formatDecimal(licenceNetUnitPrice))
                .append("|linkedQty=").append(formatDecimal(linkedPerpetualQty))
                .append("|newQty=").append(formatDecimal(newPerpetualQty))
                .append("|maintQty=").append(formatDecimal(explicitMaintenanceQty))
                .append("|priorAnnual=").append(formatDecimal(priorAnnual))
                .append("|lapsedDays=").append(lapsedDays);
        sb.append("|rungs=[");
        for (PolicyRungInput r : orderedRungs) {
            sb.append(r.rung().name())
                    .append(':').append(r.sourceId() == null ? "" : r.sourceId().trim())
                    .append(':').append(formatDecimal(r.maintenancePercent()))
                    .append(':').append(formatDecimal(r.maintenanceUpliftPct()))
                    .append(':').append(r.recalcOnLicenceChange())
                    .append(':').append(r.reinstatementPolicy() == null ? "null" :
                            r.reinstatementPolicy().enabled()
                                    + "/" + formatDecimal(r.reinstatementPolicy().feePct())
                                    + "/" + r.reinstatementPolicy().maxLapseDays()
                                    + "/" + r.reinstatementPolicy().daysInYear())
                    .append(';');
        }
        sb.append("]|sources=[");
        for (FieldSource s : fieldSources) {
            sb.append(s.field()).append('=').append(s.winningRung().name())
                    .append(':').append(s.sourceId()).append(':').append(s.resolvedValue()).append(';');
        }
        sb.append("]|out=")
                .append("effQty=").append(formatDecimal(effectiveLinkedQty))
                .append(",unitAnnual=").append(unitMaintenanceAnnual.toPlainString())
                .append(",baseAnnual=").append(baseMaintenanceAnnual.toPlainString())
                .append(",uplift=").append(upliftAmount.toPlainString())
                .append(",renewed=").append(renewedAnnual.toPlainString())
                .append(",backMaint=").append(reinstatement.backMaintenanceAmount().toPlainString())
                .append(",reinstFee=").append(reinstatement.reinstatementFeeAmount().toPlainString())
                .append(",reinstTotal=").append(reinstatement.totalReinstatementAmount().toPlainString())
                .append(",totalDue=").append(totalDue.toPlainString());
        if (forwardRemainingDays != null || arrearsAmount.signum() > 0 || provenance != null) {
            sb.append("|fwdDays=").append(forwardRemainingDays)
                    .append("/").append(prorationDaysInYear)
                    .append(",fwdAmt=").append(forwardMaintenanceAmount.toPlainString())
                    .append(",arrears=").append(arrearsAmount.toPlainString())
                    .append(",prov=").append(provenance == null ? "null"
                            : provenance.perpetualLineId() + ":" + provenance.statePeriodId() + ":" + provenance.driverReference());
        }
        return sha256(sb.toString());
    }

    private static String sha256(String canonical) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8));
            return "sha256:" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by every JVM", e);
        }
    }

    private record Resolved<T>(T value, PrecedenceRung rung, String sourceId) {
    }
}
