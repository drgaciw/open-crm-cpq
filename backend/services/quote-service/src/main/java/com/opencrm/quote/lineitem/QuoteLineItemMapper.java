package com.opencrm.quote.lineitem;

import org.mapstruct.*;

import java.util.List;

@Mapper(
        componentModel = "spring",
        nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE,
        imports = com.opencrm.quote.ramp.RampScheduleViews.class)
public interface QuoteLineItemMapper {

    @Mapping(target = "id", ignore = true)
    @Mapping(target = "uuid", ignore = true)
    @Mapping(target = "quote", ignore = true)
    @Mapping(target = "unitPrice", ignore = true)
    @Mapping(target = "discountRate", ignore = true)
    @Mapping(target = "discountAmount", ignore = true)
    @Mapping(target = "netPrice", ignore = true)
    @Mapping(target = "extendedAmount", ignore = true)
    @Mapping(target = "pricingExplanationCode", ignore = true)
    @Mapping(target = "marginFraction", ignore = true)
    @Mapping(target = "pricingWaterfallJson", ignore = true)
    @Mapping(target = "metadata", ignore = true)
    @Mapping(target = "rampSteps", ignore = true)
    @Mapping(target = "rampEscalatorStartPrice", ignore = true)
    @Mapping(target = "rampEscalatorMode", ignore = true)
    @Mapping(target = "rampEscalatorAmount", ignore = true)
    @Mapping(target = "rampEscalatorEveryMonths", ignore = true)
    @Mapping(target = "rampEscalatorCompounding", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "deleted", ignore = true)
    @Mapping(target = "lineNumber", ignore = true)
    @Mapping(target = "groupName", ignore = true)
    @Mapping(target = "poolBundleId", ignore = true)
    @Mapping(target = "serviceStart", ignore = true)
    @Mapping(target = "serviceEndExclusive", ignore = true)
    @Mapping(target = "hybridMigrationJson", ignore = true)
    @Mapping(target = "initialProrationJson", ignore = true)
    QuoteLineItem toEntity(LineItemCreateRequest request);

    @Mapping(target = "schedule", expression = "java(RampScheduleViews.toDto(lineItem))")
    @Mapping(target = "pricedPeriods", expression = "java(com.opencrm.quote.ramp.RampPricingSnapshot.pricedPeriods(lineItem))")
    @Mapping(target = "pricingRevision", expression = "java(com.opencrm.quote.quote.QuotePricingTrace.storedRevision(lineItem))")
    @Mapping(target = "pricingReason", expression = "java(com.opencrm.quote.quote.QuotePricingTrace.storedReason(lineItem))")
    @Mapping(target = "hybridMigration", ignore = true)
    @Mapping(target = "initialProration", ignore = true)
    QuoteLineItemDto toDto(QuoteLineItem lineItem);

    @Mapping(target = "id", ignore = true)
    @Mapping(target = "uuid", ignore = true)
    @Mapping(target = "quote", ignore = true)
    @Mapping(target = "productExternalId", ignore = true)
    @Mapping(target = "unitPrice", ignore = true)
    @Mapping(target = "discountRate", ignore = true)
    @Mapping(target = "discountAmount", ignore = true)
    @Mapping(target = "netPrice", ignore = true)
    @Mapping(target = "extendedAmount", ignore = true)
    @Mapping(target = "pricingExplanationCode", ignore = true)
    @Mapping(target = "marginFraction", ignore = true)
    @Mapping(target = "pricingWaterfallJson", ignore = true)
    @Mapping(target = "metadata", ignore = true)
    @Mapping(target = "rampSteps", ignore = true)
    @Mapping(target = "rampEscalatorStartPrice", ignore = true)
    @Mapping(target = "rampEscalatorMode", ignore = true)
    @Mapping(target = "rampEscalatorAmount", ignore = true)
    @Mapping(target = "rampEscalatorEveryMonths", ignore = true)
    @Mapping(target = "rampEscalatorCompounding", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "deleted", ignore = true)
    @Mapping(target = "lineNumber", ignore = true)
    @Mapping(target = "configurationHash", ignore = true)
    @Mapping(target = "groupName", ignore = true)
    @Mapping(target = "poolBundleId", ignore = true)
    @Mapping(target = "serviceStart", ignore = true)
    @Mapping(target = "serviceEndExclusive", ignore = true)
    @Mapping(target = "hybridMigrationJson", ignore = true)
    @Mapping(target = "initialProrationJson", ignore = true)
    void updateEntity(LineItemCreateRequest request, @MappingTarget QuoteLineItem lineItem);

    List<QuoteLineItemDto> toDtoList(List<QuoteLineItem> lineItems);
}
