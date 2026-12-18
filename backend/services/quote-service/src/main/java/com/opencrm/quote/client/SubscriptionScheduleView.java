package com.opencrm.quote.client;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Data @Builder @NoArgsConstructor @AllArgsConstructor
@com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown=true)
public class SubscriptionScheduleView {
    private String subscriptionNumber;
    private String customerId;
    private String currencyCode;
    private String status;
    private LocalDate startDate;
    private LocalDate endDate;
    private Long commercialRevision;
    private Long subscriptionId;
    private Boolean canonicalLinkageVerified;
    private UUID canonicalCustomerAccountId;
    private List<Line> lines;
    private BigDecimal activeMrr, activeArr, exitMrr, exitArr;
    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown=true)
    public static class Line {
        private String acceptedLineUuid, productExternalId, productName, provenance;
        private UUID canonicalContractLineId;
        private String productType, lineItemType, billingFrequency;
        private LocalDate billingAnchorDate;
        private List<Period> periods;
    }
    @Data @Builder @NoArgsConstructor @AllArgsConstructor(access = AccessLevel.PRIVATE)
    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown=true)
    public static class Period {
        private Integer sequence, startMonth, months;
        @JsonProperty("quantity")
        private BigDecimal quantity;
        private LocalDate startDate, endDate;
        private LocalDate contractedEndDate;
        private BigDecimal netUnitPrice, netMonthly, periodAmount, grossPeriodAmount, migrationCredit;
        private BigDecimal discountRate, priorListUnit;
        private List<String> explanationCodes;
        private Boolean upliftAlreadyApplied;
        private boolean applied, retired;

        // CAM sends decimal quantities. Keep the original Java API for integer-based consumers.
        public Period(Integer sequence, Integer startMonth, Integer months, Integer quantity,
                      LocalDate startDate, LocalDate endDate, LocalDate contractedEndDate,
                      BigDecimal netUnitPrice, BigDecimal netMonthly, BigDecimal periodAmount,
                      BigDecimal grossPeriodAmount, BigDecimal migrationCredit, BigDecimal discountRate,
                      BigDecimal priorListUnit, List<String> explanationCodes, Boolean upliftAlreadyApplied,
                      boolean applied, boolean retired) {
            this(sequence, startMonth, months, decimal(quantity), startDate, endDate, contractedEndDate,
                    netUnitPrice, netMonthly, periodAmount, grossPeriodAmount, migrationCredit, discountRate,
                    priorListUnit, explanationCodes, upliftAlreadyApplied, applied, retired);
        }

        private static BigDecimal decimal(Integer value) {
            return value == null ? null : BigDecimal.valueOf(value);
        }

        public static class PeriodBuilder {
            public PeriodBuilder quantity(Integer value) {
                this.quantity = decimal(value);
                return this;
            }
        }

        @JsonIgnore public Integer getQuantity() {
            return quantity == null ? null : quantity.intValue();
        }

        @JsonIgnore public void setQuantity(Integer value) {
            quantity = decimal(value);
        }

        public boolean hasWholeQuantity() {
            return quantity != null && quantity.compareTo(BigDecimal.valueOf(quantity.intValue())) == 0;
        }
    }
}
