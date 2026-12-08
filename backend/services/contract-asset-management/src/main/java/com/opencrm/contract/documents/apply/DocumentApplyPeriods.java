package com.opencrm.contract.documents.apply;

import com.opencrm.contract.domain.Subscription;
import com.opencrm.contract.domain.SubscriptionRatePeriod;
import com.opencrm.contract.domain.documents.ActionCode;
import com.opencrm.contract.domain.documents.AmendmentApplicationUnit;
import com.opencrm.contract.repository.SubscriptionRatePeriodRepository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Add, Update, Remove, Terminate, Swap, and Upgrade against rate periods. Amounts are copied. Nothing is repriced. */
final class DocumentApplyPeriods {

    private DocumentApplyPeriods() {
    }

    static String blockReason(AmendmentApplicationUnit unit, Subscription subscription, List<ApplyLine> lines,
                              List<SubscriptionRatePeriod> periods, String observedPricebook) {
        return blockReason(unit, subscription, lines, periods, observedPricebook, null);
    }

    static String blockReason(AmendmentApplicationUnit unit, Subscription subscription, List<ApplyLine> lines,
                              List<SubscriptionRatePeriod> periods, String observedPricebook,
                              LocalDate contractEndDate) {
        if (subscription == null || !Objects.equals(subscription.getCommercialRevision(), unit.getObservedCommercialRevision())) {
            return "V3";
        }
        for (ApplyLine line : lines) {
            String lineReason = lineReason(line, periods, observedPricebook, contractEndDate);
            if (lineReason != null) {
                return lineReason;
            }
        }
        return null;
    }

    static String detail(String code) {
        return switch (code) {
            case "TARGET_CONTRACT_UNSET" -> "target subscription has no contract link";
            case "TARGET_CONTRACT_MISMATCH" -> "target subscription is not linked to the document contract in its tenant";
            case "CUSTOMER_ACCOUNT_MISMATCH" ->
                    "subscription customer_account_id does not equal the linked contract customer_account_id";
            case "CUSTOMER_ACCOUNT_UNSET" -> "subscription has contract_id but customer_account_id is null";
            case "TENANT_MISMATCH" -> "subscription tenant_id does not equal the linked contract tenant_id";
            case "TENANT_UNSET" -> "subscription has contract_id but tenant_id is null";
            case "V3" -> "observed commercial revision does not match the subscription";
            case "V4" -> "source accepted line is missing or retired";
            case "V9" -> "pinned pricebook version differs at apply";
            case "CO_TERM_MISSING" -> "the new period has no co-term end date";
            case "CO_TERM_MISMATCH" -> "the new period effective_to does not match the contract end date";
            case "START_DATE_MISSING" -> "the change line or source period has no start date";
            case "ACTION_NOT_IN_SLICE" -> "the action is outside Add, Update, Remove, Terminate, Swap, and Upgrade";
            default -> code;
        };
    }

    /** @return change-line id to the accepted-line id opened by that line, when one was opened */
    static Map<UUID, String> write(Subscription subscription, int revisionNo, List<ApplyLine> lines,
                                   List<SubscriptionRatePeriod> periods, SubscriptionRatePeriodRepository rates,
                                   DocumentApplyGateway gateway) {
        Map<UUID, String> opened = new LinkedHashMap<>();
        for (ApplyLine line : lines) {
            switch (line.action()) {
                case ADD -> opened.put(line.id(),
                        open(subscription, revisionNo, line, null, null, rates, gateway).getAcceptedLineUuid());
                case UPDATE, UPGRADE, SWAP -> {
                    SubscriptionRatePeriod source = close(line, periods, rates);
                    opened.put(line.id(), open(subscription, revisionNo, line, source, line.sourceAcceptedLineUuid(),
                            rates, gateway).getAcceptedLineUuid());
                }
                case REMOVE, TERMINATE -> close(line, periods, rates);
                case NO_CHANGE, RENEW, DOWNGRADE, CONVERT_METRIC, SUSPEND, RESUME ->
                        throw new IllegalStateException("blocked actions are not written");
            }
        }
        return opened;
    }

    private static String lineReason(ApplyLine line, List<SubscriptionRatePeriod> periods, String observedPricebook,
                                     LocalDate contractEndDate) {
        return switch (line.action()) {
            case ADD, UPDATE, REMOVE, UPGRADE, SWAP, TERMINATE ->
                    sliceReason(line, periods, observedPricebook, contractEndDate);
            case NO_CHANGE, RENEW, DOWNGRADE, CONVERT_METRIC, SUSPEND, RESUME -> "ACTION_NOT_IN_SLICE";
        };
    }

    private static String sliceReason(ApplyLine line, List<SubscriptionRatePeriod> periods, String observedPricebook,
                                      LocalDate contractEndDate) {
        if (line.effectiveFrom() == null) {
            return "START_DATE_MISSING";
        }
        if (line.action() == ActionCode.UPDATE || line.action() == ActionCode.REMOVE
                || line.action() == ActionCode.UPGRADE || line.action() == ActionCode.SWAP
                || line.action() == ActionCode.TERMINATE) {
            List<SubscriptionRatePeriod> sources = openSources(periods, line);
            if (sources.isEmpty()) {
                return "V4";
            }
            // A null source start is not "before" the effective date. Block; do not close or retire.
            if (sources.stream().anyMatch(period -> period.getStartDate() == null)) {
                return "START_DATE_MISSING";
            }
        }
        if (observedPricebook != null && !observedPricebook.equals(line.pricebookVersion())) {
            return "V9";
        }
        if (line.action() != ActionCode.REMOVE && line.action() != ActionCode.TERMINATE && line.effectiveTo() == null) {
            return "CO_TERM_MISSING";
        }
        if (line.action() == ActionCode.ADD && contractEndDate != null && !line.effectiveTo().equals(contractEndDate)) {
            return "CO_TERM_MISMATCH";
        }
        return null;
    }

    private static SubscriptionRatePeriod close(ApplyLine line, List<SubscriptionRatePeriod> periods,
                                                SubscriptionRatePeriodRepository rates) {
        SubscriptionRatePeriod first = null;
        LocalDate effective = line.effectiveFrom();
        for (SubscriptionRatePeriod old : openSources(periods, line)) {
            old.setEffectiveEndDate(effective.minusDays(1));
            if (!old.getStartDate().isBefore(effective)) {
                old.setRetired(true);
            }
            rates.save(old);
            if (first == null) {
                first = old;
            }
        }
        return first;
    }

    private static SubscriptionRatePeriod open(Subscription subscription, int revisionNo, ApplyLine line,
                                                SubscriptionRatePeriod source, String sourceLine,
                                                SubscriptionRatePeriodRepository rates, DocumentApplyGateway gateway) {
        LocalDate start = line.effectiveFrom();
        LocalDate anchor = source == null || source.getBillingAnchorDate() == null ? start : source.getBillingAnchorDate();
        BigDecimal price = source != null && source.getNetUnitPrice() != null ? source.getNetUnitPrice() : line.unitPrice();
        BigDecimal monthly = source == null ? null : source.getNetMonthly();
        SubscriptionRatePeriod created = SubscriptionRatePeriod.builder()
                .subscriptionId(subscription.getId())
                .acceptedLineUuid(UUID.randomUUID().toString())
                .sourceLineUuid(sourceLine)
                .productExternalId(line.productExternalId())
                .productName(line.productExternalId())
                .sequence(1)
                .startDate(start)
                .billingAnchorDate(anchor)
                .endDate(line.effectiveTo())
                .effectiveEndDate(line.effectiveTo())
                .quantity(line.endQty())
                .netUnitPrice(price)
                .netMonthly(monthly)
                .provenance("DOCUMENT_APPLY")
                .build();
        // Flush before the JDBC trace update. JdbcTemplate does not see an unflushed INSERT,
        // so the line id would stay null after commit.
        rates.saveAndFlush(created);
        gateway.bindAmendmentLine(created.getId(), line.id(), revisionNo);
        return created;
    }

    private static List<SubscriptionRatePeriod> openSources(List<SubscriptionRatePeriod> periods, ApplyLine line) {
        return periods.stream()
                .filter(period -> !period.isDeleted() && !period.isRetired())
                .filter(period -> line.sourceAcceptedLineUuid() != null
                        && line.sourceAcceptedLineUuid().equals(period.getAcceptedLineUuid()))
                // A null effective end is open-ended coverage, so it still matches.
                // A null change-line start is not a date to compare; sliceReason blocks it first.
                .filter(period -> {
                    LocalDate effectiveFrom = line.effectiveFrom();
                    if (effectiveFrom == null) {
                        return false;
                    }
                    LocalDate effectiveEnd = period.getEffectiveEndDate();
                    return effectiveEnd == null || !effectiveEnd.isBefore(effectiveFrom);
                })
                .toList();
    }
}
