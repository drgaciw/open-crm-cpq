package com.opencrm.product.familyoffer;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.product.catalog.ProductTenantResolver;
import com.opencrm.product.familyoffer.FamilyOfferDtos.ChannelOfferDto;
import com.opencrm.product.familyoffer.FamilyOfferDtos.ChannelOfferSearchRequest;
import com.opencrm.product.familyoffer.FamilyOfferDtos.CreateChannelOfferRequest;
import com.opencrm.product.familyoffer.FamilyOfferDtos.CreateFamilyRequest;
import com.opencrm.product.familyoffer.FamilyOfferDtos.CreateVariantRequest;
import com.opencrm.product.familyoffer.FamilyOfferDtos.LegacyMigrationResultDto;
import com.opencrm.product.familyoffer.FamilyOfferDtos.LegacyProductMigrationRequest;
import com.opencrm.product.familyoffer.FamilyOfferDtos.OfferSelectionRequest;
import com.opencrm.product.familyoffer.FamilyOfferDtos.OfferSelectionResultDto;
import com.opencrm.product.familyoffer.FamilyOfferDtos.ProductFamilyDto;
import com.opencrm.product.familyoffer.FamilyOfferDtos.SellableVariantDto;
import com.opencrm.security.Caller;
import com.opencrm.security.SecurityUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * DRG-1065 (N3.1..N3.2): Manages the 3-layer Product Family -> Sellable Variant -> Dated Channel Offer
 * structure with strict duplicate-axis rejection, isolated channel withdrawal preserving prior commitments,
 * partner/dealer account authorization, and deterministic legacy single-SKU default-offer migration.
 */
@Service
public class FamilyVariantOfferService {

    public static final String DEFAULT_DIRECT_OFFER_CODE = "DEFAULT_DIRECT";
    public static final String ERR_PARTNER_ACCOUNT_NOT_AUTHORIZED = "PARTNER_ACCOUNT_NOT_AUTHORIZED";
    public static final String ERR_OFFER_WITHDRAWN_OR_EXPIRED = "OFFER_WITHDRAWN_OR_EXPIRED";
    public static final String ERR_CHANNEL_MISMATCH = "OFFER_CHANNEL_MISMATCH";

    private static final JsonMapper CANONICAL = JsonMapper.builder()
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build();

    private static final TypeReference<Map<String, String>> STRING_MAP = new TypeReference<>() {
    };
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };
    private static final TypeReference<Set<String>> STRING_SET = new TypeReference<>() {
    };

    private final ProductFamilyRepository familyRepository;
    private final ProductSellableVariantRepository variantRepository;
    private final ProductChannelOfferRepository offerRepository;
    private final Clock clock;

    @Autowired
    public FamilyVariantOfferService(
            ProductFamilyRepository familyRepository,
            ProductSellableVariantRepository variantRepository,
            ProductChannelOfferRepository offerRepository) {
        this(familyRepository, variantRepository, offerRepository, Clock.systemUTC());
    }

    FamilyVariantOfferService(
            ProductFamilyRepository familyRepository,
            ProductSellableVariantRepository variantRepository,
            ProductChannelOfferRepository offerRepository,
            Clock clock) {
        this.familyRepository = familyRepository;
        this.variantRepository = variantRepository;
        this.offerRepository = offerRepository;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Transactional
    public ProductFamilyDto createFamily(CreateFamilyRequest request) {
        if (request == null || isBlank(request.familyCode()) || isBlank(request.name())) {
            throw new BusinessException("familyCode and name are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        String tenantId = requireTenant();
        String code = request.familyCode().trim();
        if (familyRepository.findByTenantIdAndFamilyCodeAndDeletedFalse(tenantId, code).isPresent()) {
            throw new BusinessException("Product family already exists: " + code,
                    HttpStatus.CONFLICT, "DUPLICATE_FAMILY_CODE");
        }
        Map<String, String> specs = request.commonSpecs() == null ? Map.of() : new TreeMap<>(request.commonSpecs());
        List<String> axes = cleanAxes(request.declaredAxes());

        ProductFamily entity = ProductFamily.builder()
                .tenantId(tenantId)
                .familyCode(code)
                .name(request.name().trim())
                .commonSpecsJson(CANONICAL.writeValueAsString(specs))
                .declaredAxesJson(CANONICAL.writeValueAsString(axes))
                .build();
        entity.setCreatedBy(currentActorId());
        return toFamilyDto(familyRepository.save(entity));
    }

    /**
     * N3.2: Creates a sellable variant inside a family, rejecting any duplicate combination of variant axes
     * with {@code 409 DUPLICATE_VARIANT_AXES} carrying the conflicting existing variant ID &amp; SKU.
     */
    @Transactional
    public SellableVariantDto createVariant(CreateVariantRequest request) {
        if (request == null || request.familyId() == null || isBlank(request.sku())
                || isBlank(request.fulfillmentIdentity()) || isBlank(request.orderIdentifier())) {
            throw new BusinessException("familyId, sku, fulfillmentIdentity, and orderIdentifier are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        String tenantId = requireTenant();
        ProductFamily family = familyRepository.findByIdAndTenantIdAndDeletedFalse(request.familyId(), tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("ProductFamily", request.familyId()));

        List<String> declaredAxes = readList(family.getDeclaredAxesJson());
        Map<String, String> normalizedAxes = normalizeAndValidateAxes(declaredAxes, request.axisValues());
        String axisSignature = "axes:" + sha256Hex(CANONICAL.writeValueAsString(normalizedAxes));

        Optional<ProductSellableVariant> conflicting = variantRepository
                .findByTenantIdAndFamilyIdAndAxisSignatureAndDeletedFalse(tenantId, family.getId(), axisSignature);
        if (conflicting.isPresent()) {
            throw new DuplicateVariantAxesException(conflicting.get().getId(), conflicting.get().getSku());
        }

        if (variantRepository.findByTenantIdAndSkuAndDeletedFalse(tenantId, request.sku().trim()).isPresent()) {
            throw new BusinessException("Variant SKU already exists: " + request.sku(),
                    HttpStatus.CONFLICT, "DUPLICATE_VARIANT_SKU");
        }

        ProductSellableVariant entity = ProductSellableVariant.builder()
                .tenantId(tenantId)
                .familyId(family.getId())
                .sku(request.sku().trim())
                .fulfillmentIdentity(request.fulfillmentIdentity().trim())
                .orderIdentifier(request.orderIdentifier().trim())
                .axisValuesJson(CANONICAL.writeValueAsString(normalizedAxes))
                .axisSignature(axisSignature)
                .build();
        entity.setCreatedBy(currentActorId());
        return toVariantDto(variantRepository.save(entity));
    }

    @Transactional
    public ChannelOfferDto createChannelOffer(CreateChannelOfferRequest request) {
        if (request == null || request.variantId() == null || isBlank(request.offerCode())
                || isBlank(request.channel()) || isBlank(request.market())
                || isBlank(request.termCode()) || isBlank(request.priceBookRef())
                || request.effectiveFrom() == null) {
            throw new BusinessException(
                    "variantId, offerCode, channel, market, termCode, priceBookRef, and effectiveFrom are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        if (request.effectiveTo() != null && request.effectiveTo().isBefore(request.effectiveFrom())) {
            throw new BusinessException("effectiveTo must be on or after effectiveFrom",
                    HttpStatus.UNPROCESSABLE_CONTENT, "INVALID_OFFER_DATES");
        }
        String tenantId = requireTenant();
        ProductSellableVariant variant = variantRepository.findByIdAndTenantIdAndDeletedFalse(request.variantId(), tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("ProductSellableVariant", request.variantId()));

        Map<String, String> localized = request.localizedContent() == null
                ? Map.of() : new TreeMap<>(request.localizedContent());
        Set<String> partners = request.authorizedPartnerAccounts() == null
                ? Set.of() : Set.copyOf(request.authorizedPartnerAccounts());

        ProductChannelOffer entity = ProductChannelOffer.builder()
                .tenantId(tenantId)
                .variantId(variant.getId())
                .offerCode(request.offerCode().trim())
                .offerVersion(1)
                .channel(request.channel().trim().toUpperCase(Locale.ROOT))
                .market(request.market().trim().toUpperCase(Locale.ROOT))
                .termCode(request.termCode().trim())
                .assortment(isBlank(request.assortment()) ? null : request.assortment().trim())
                .localizedContentJson(CANONICAL.writeValueAsString(localized))
                .priceBookRef(request.priceBookRef().trim())
                .effectiveFrom(request.effectiveFrom())
                .effectiveTo(request.effectiveTo())
                .status("ACTIVE")
                .requiresPartnerAuth(request.requiresPartnerAuth())
                .authorizedPartnerAccountsJson(CANONICAL.writeValueAsString(partners))
                .build();
        entity.setCreatedBy(currentActorId());
        return toOfferDto(offerRepository.save(entity), variant);
    }

    /**
     * N3.1: Withdraws a single channel offer at {@code cutoffDate} without affecting sibling offers on the same variant.
     */
    @Transactional
    public ChannelOfferDto withdrawOffer(Long offerId, LocalDate cutoffDate) {
        if (offerId == null || cutoffDate == null) {
            throw new BusinessException("offerId and cutoffDate are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        String tenantId = requireTenant();
        ProductChannelOffer offer = offerRepository.findByIdAndTenantIdAndDeletedFalse(offerId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("ProductChannelOffer", offerId));
        if (cutoffDate.isBefore(offer.getEffectiveFrom())) {
            throw new BusinessException("cutoffDate cannot precede offer effectiveFrom",
                    HttpStatus.UNPROCESSABLE_CONTENT, "INVALID_CUTOFF_DATE");
        }
        offer.setEffectiveTo(cutoffDate);
        offer.setStatus("WITHDRAWN");
        offer.setUpdatedBy(currentActorId());
        ProductChannelOffer saved = offerRepository.save(offer);
        ProductSellableVariant variant = variantRepository.findByIdAndTenantIdAndDeletedFalse(saved.getVariantId(), tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("ProductSellableVariant", saved.getVariantId()));
        return toOfferDto(saved, variant);
    }

    /**
     * N3.1: Channel- and market-isolated catalog offer search enforcing effective/withdrawal windows and
     * partner/dealer account authorization so sibling channel offers/terms/priceBookRefs never leak across channels.
     */
    @Transactional(readOnly = true)
    public List<ChannelOfferDto> searchOffers(ChannelOfferSearchRequest request) {
        if (request == null || isBlank(request.channel()) || isBlank(request.market())) {
            throw new BusinessException("channel and market are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        String tenantId = requireTenant();
        String channel = request.channel().trim().toUpperCase(Locale.ROOT);
        String market = request.market().trim().toUpperCase(Locale.ROOT);
        LocalDate asOf = request.asOf() != null ? request.asOf() : LocalDate.now(clock);

        List<ProductChannelOffer> candidates = offerRepository
                .findByTenantIdAndChannelAndMarketAndDeletedFalse(tenantId, channel, market);

        List<ChannelOfferDto> results = new ArrayList<>();
        Set<String> seenFulfillmentIds = new LinkedHashSet<>();
        for (ProductChannelOffer offer : candidates.stream()
                .sorted(Comparator.comparing(ProductChannelOffer::getOfferCode)
                        .thenComparingInt(ProductChannelOffer::getOfferVersion))
                .toList()) {
            if (!isEffectiveForNewSales(offer, asOf)) {
                continue;
            }
            if (offer.isRequiresPartnerAuth() && !isPartnerAuthorized(offer, request.accountId())) {
                continue;
            }
            Optional<ProductSellableVariant> variantOpt = variantRepository
                    .findByIdAndTenantIdAndDeletedFalse(offer.getVariantId(), tenantId);
            if (variantOpt.isEmpty()) {
                continue;
            }
            ProductSellableVariant variant = variantOpt.get();
            // Ensure zero duplicate fulfillment items leak into the same channel result
            if (seenFulfillmentIds.add(variant.getFulfillmentIdentity() + "|" + offer.getOfferCode())) {
                results.add(toOfferDto(offer, variant));
            }
        }
        return List.copyOf(results);
    }

    /**
     * N3.1: Selects an offer enforcing channel isolation, partner/dealer account authorization, withdrawal cutoffs,
     * and pinned offer-version preservation for prior dealer commitments.
     */
    @Transactional(readOnly = true)
    public OfferSelectionResultDto selectOffer(OfferSelectionRequest request) {
        if (request == null || request.offerId() == null || isBlank(request.channel())) {
            throw new BusinessException("offerId and channel are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        String tenantId = requireTenant();
        String requestedChannel = request.channel().trim().toUpperCase(Locale.ROOT);
        LocalDate asOf = request.asOf() != null ? request.asOf() : LocalDate.now(clock);

        ProductChannelOffer offer = offerRepository.findByIdAndTenantIdAndDeletedFalse(request.offerId(), tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("ProductChannelOffer", request.offerId()));

        if (!Objects.equals(offer.getChannel(), requestedChannel)) {
            throw new BusinessException(
                    "Offer " + offer.getOfferCode() + " belongs to channel " + offer.getChannel()
                            + " and cannot be selected from " + requestedChannel,
                    HttpStatus.FORBIDDEN, ERR_CHANNEL_MISMATCH);
        }

        if (offer.isRequiresPartnerAuth() && !isPartnerAuthorized(offer, request.accountId())) {
            throw new BusinessException(
                    "Account '" + Objects.toString(request.accountId(), "")
                            + "' is not authorized for partner/dealer offer " + offer.getOfferCode(),
                    HttpStatus.FORBIDDEN, ERR_PARTNER_ACCOUNT_NOT_AUTHORIZED);
        }

        ProductSellableVariant variant = variantRepository.findByIdAndTenantIdAndDeletedFalse(offer.getVariantId(), tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("ProductSellableVariant", offer.getVariantId()));

        if (request.priorCommitment()) {
            int targetVersion = request.pinnedOfferVersion() != null
                    ? request.pinnedOfferVersion() : offer.getOfferVersion();
            ProductChannelOffer pinned = offerRepository
                    .findByTenantIdAndVariantIdAndOfferCodeAndOfferVersionAndDeletedFalse(
                            tenantId, variant.getId(), offer.getOfferCode(), targetVersion)
                    .orElse(offer);
            ChannelOfferDto dto = toOfferDto(pinned, variant);
            return new OfferSelectionResultDto(
                    true, null, dto, variant.getFulfillmentIdentity(), variant.getOrderIdentifier(),
                    pinned.getPriceBookRef(), pinned.getOfferVersion());
        }

        if (!isEffectiveForNewSales(offer, asOf)) {
            return new OfferSelectionResultDto(
                    false, ERR_OFFER_WITHDRAWN_OR_EXPIRED, toOfferDto(offer, variant),
                    variant.getFulfillmentIdentity(), variant.getOrderIdentifier(),
                    offer.getPriceBookRef(), offer.getOfferVersion());
        }

        return new OfferSelectionResultDto(
                true, null, toOfferDto(offer, variant),
                variant.getFulfillmentIdentity(), variant.getOrderIdentifier(),
                offer.getPriceBookRef(), offer.getOfferVersion());
    }

    /**
     * N3.2: Deterministically migrates a legacy single-SKU product to a 1-family, 1-variant, 1-default-offer
     * ({@code DEFAULT_DIRECT}) model preserving exact SKU, {@code fulfillmentIdentity}, and {@code orderIdentifier},
     * with idempotent replay behavior.
     */
    @Transactional
    public LegacyMigrationResultDto migrateLegacySingleSku(LegacyProductMigrationRequest request) {
        if (request == null || isBlank(request.sku()) || isBlank(request.name())
                || isBlank(request.fulfillmentIdentity()) || isBlank(request.orderIdentifier())
                || isBlank(request.defaultPriceBookRef())) {
            throw new BusinessException(
                    "sku, name, fulfillmentIdentity, orderIdentifier, and defaultPriceBookRef are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        String tenantId = requireTenant();
        String sku = request.sku().trim();
        String familyCode = "LEGACY:" + sku;

        Optional<ProductFamily> existingFamily = familyRepository
                .findByTenantIdAndFamilyCodeAndDeletedFalse(tenantId, familyCode);
        Optional<ProductSellableVariant> existingVariant = variantRepository
                .findByTenantIdAndSkuAndDeletedFalse(tenantId, sku);

        if (existingFamily.isPresent() && existingVariant.isPresent()) {
            Optional<ProductChannelOffer> existingOffer = offerRepository
                    .findByTenantIdAndVariantIdAndOfferCodeAndOfferVersionAndDeletedFalse(
                            tenantId, existingVariant.get().getId(), DEFAULT_DIRECT_OFFER_CODE, 1);
            if (existingOffer.isPresent()) {
                return new LegacyMigrationResultDto(
                        toFamilyDto(existingFamily.get()),
                        toVariantDto(existingVariant.get()),
                        toOfferDto(existingOffer.get(), existingVariant.get()),
                        true);
            }
        }

        ProductFamilyDto familyDto = existingFamily.map(this::toFamilyDto)
                .orElseGet(() -> createFamily(new CreateFamilyRequest(
                        familyCode,
                        request.name().trim(),
                        Map.of("legacyProductId", String.valueOf(request.legacyProductId())),
                        List.of("legacy"))));

        SellableVariantDto variantDto = existingVariant.map(this::toVariantDto)
                .orElseGet(() -> createVariant(new CreateVariantRequest(
                        familyDto.id(),
                        sku,
                        request.fulfillmentIdentity().trim(),
                        request.orderIdentifier().trim(),
                        Map.of("legacy", "DEFAULT"))));

        LocalDate effFrom = request.effectiveFrom() != null ? request.effectiveFrom() : LocalDate.now(clock);
        String market = isBlank(request.defaultMarket()) ? "US" : request.defaultMarket().trim().toUpperCase(Locale.ROOT);
        ChannelOfferDto offerDto = createChannelOffer(new CreateChannelOfferRequest(
                variantDto.id(),
                DEFAULT_DIRECT_OFFER_CODE,
                "DIRECT",
                market,
                "STANDARD",
                "DEFAULT",
                Map.of("en-US", request.name().trim()),
                request.defaultPriceBookRef().trim(),
                effFrom,
                null,
                false,
                Set.of()));

        return new LegacyMigrationResultDto(familyDto, variantDto, offerDto, false);
    }

    private static boolean isEffectiveForNewSales(ProductChannelOffer offer, LocalDate asOf) {
        if (asOf.isBefore(offer.getEffectiveFrom())) {
            return false;
        }
        if (offer.getEffectiveTo() != null && asOf.isAfter(offer.getEffectiveTo())) {
            return false;
        }
        return !("WITHDRAWN".equalsIgnoreCase(offer.getStatus()) && offer.getEffectiveTo() == null);
    }

    private static boolean isPartnerAuthorized(ProductChannelOffer offer, String accountId) {
        if (isBlank(accountId)) {
            return false;
        }
        Set<String> allowed = readSet(offer.getAuthorizedPartnerAccountsJson());
        return allowed.contains(accountId.trim());
    }

    private static Map<String, String> normalizeAndValidateAxes(
            List<String> declaredAxes, Map<String, String> axisValues) {
        Map<String, String> input = axisValues == null ? Map.of() : axisValues;
        Map<String, String> sorted = new TreeMap<>();
        for (String axis : declaredAxes) {
            String value = input.get(axis);
            if (isBlank(value)) {
                throw new BusinessException("Missing value for declared variant axis '" + axis + "'",
                        HttpStatus.UNPROCESSABLE_CONTENT, "MISSING_VARIANT_AXIS");
            }
            sorted.put(axis, value.trim());
        }
        for (String provided : input.keySet()) {
            if (!declaredAxes.contains(provided)) {
                throw new BusinessException("Undeclared variant axis '" + provided + "'",
                        HttpStatus.UNPROCESSABLE_CONTENT, "UNDECLARED_VARIANT_AXIS");
            }
        }
        return sorted;
    }

    private ProductFamilyDto toFamilyDto(ProductFamily f) {
        return new ProductFamilyDto(
                f.getId(), f.getFamilyCode(), f.getName(),
                readMap(f.getCommonSpecsJson()), readList(f.getDeclaredAxesJson()));
    }

    private SellableVariantDto toVariantDto(ProductSellableVariant v) {
        return new SellableVariantDto(
                v.getId(), v.getFamilyId(), v.getSku(), v.getFulfillmentIdentity(), v.getOrderIdentifier(),
                readMap(v.getAxisValuesJson()), v.getAxisSignature());
    }

    private ChannelOfferDto toOfferDto(ProductChannelOffer o, ProductSellableVariant v) {
        return new ChannelOfferDto(
                o.getId(), o.getVariantId(), v.getSku(), v.getFulfillmentIdentity(), v.getOrderIdentifier(),
                o.getOfferCode(), o.getOfferVersion(), o.getChannel(), o.getMarket(), o.getTermCode(),
                o.getAssortment(), readMap(o.getLocalizedContentJson()), o.getPriceBookRef(),
                o.getEffectiveFrom(), o.getEffectiveTo(), o.getStatus(), o.isRequiresPartnerAuth());
    }

    private static List<String> cleanAxes(List<String> axes) {
        if (axes == null || axes.isEmpty()) {
            return List.of();
        }
        Set<String> seen = new LinkedHashSet<>();
        for (String axis : axes) {
            if (!isBlank(axis)) {
                seen.add(axis.trim());
            }
        }
        return List.copyOf(seen);
    }

    private static Map<String, String> readMap(String json) {
        if (isBlank(json)) {
            return Map.of();
        }
        return CANONICAL.readValue(json, STRING_MAP);
    }

    private static List<String> readList(String json) {
        if (isBlank(json)) {
            return List.of();
        }
        return CANONICAL.readValue(json, STRING_LIST);
    }

    private static Set<String> readSet(String json) {
        if (isBlank(json)) {
            return Set.of();
        }
        return CANONICAL.readValue(json, STRING_SET);
    }

    private static String requireTenant() {
        String tenantId = ProductTenantResolver.currentTenantId();
        if (tenantId == null || tenantId.isBlank()) {
            throw new BusinessException("Verified tenant claim (tid) is required",
                    HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        }
        return tenantId;
    }

    private static String currentActorId() {
        return SecurityUtils.getCurrentCaller()
                .map(Caller::actorId)
                .filter(id -> !id.isBlank())
                .orElse("service:product-service");
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
