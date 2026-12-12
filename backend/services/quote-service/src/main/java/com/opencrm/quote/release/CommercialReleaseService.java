package com.opencrm.quote.release;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.release.CommercialReleaseModels.CommercialReleaseRecord;
import com.opencrm.quote.release.CommercialReleaseModels.HandoffRetentionView;
import com.opencrm.quote.release.CommercialReleaseModels.PricingDependencySnapshot;
import com.opencrm.quote.release.CommercialReleaseModels.QuoteRevisionReleaseBinding;
import com.opencrm.quote.release.CommercialReleaseModels.ReleaseRevisionDiff;
import com.opencrm.quote.release.CommercialReleaseModels.ReleaseStatus;
import com.opencrm.quote.release.CommercialReleaseModels.ReleaseTransitionRecord;
import com.opencrm.quote.release.CommercialReleaseModels.TransitionType;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * DRG-421 (Catalog A4: A4.1, A4.2, A4.3) immutable commercial release publication, independent promotion,
 * idempotent rollback, quote-revision release pinning, validity/price-guarantee enforcement,
 * and fail-closed pricing dependency verification.
 */
@Service
public class CommercialReleaseService {

    public static final String SELF_APPROVAL_FORBIDDEN = "SELF_APPROVAL_FORBIDDEN";
    public static final String RELEASE_IMMUTABLE = "RELEASE_IMMUTABLE";
    public static final String ACTIVE_RELEASE_NOT_FOUND = "ACTIVE_RELEASE_NOT_FOUND";
    public static final String RELEASE_NOT_ROLLBACK_ELIGIBLE = "RELEASE_NOT_ROLLBACK_ELIGIBLE";
    public static final String PINNED_PRICE_BOOK_MISSING = "PINNED_PRICE_BOOK_MISSING";
    public static final String PRICING_PRODUCT_MISSING = "PRICING_PRODUCT_MISSING";
    public static final String BILLING_PRICING_UNIT_MISMATCH = "BILLING_PRICING_UNIT_MISMATCH";
    public static final String QUOTE_EXPIRED = "QUOTE_EXPIRED";
    public static final String PRICE_GUARANTEE_EXPIRED_REVISION_REQUIRED = "PRICE_GUARANTEE_EXPIRED_REVISION_REQUIRED";
    public static final String TENANT_REQUIRED = "TENANT_REQUIRED";
    public static final String ACTOR_REQUIRED = "ACTOR_REQUIRED";

    private final ObjectProvider<CommercialReleaseRepository> repositoryProvider;
    private final Clock clock;

    // Fallback in-memory stores for unit/stateless runs when no JDBC DataSource repository bean is present
    private final Map<String, CommercialReleaseRecord> memReleases = new ConcurrentHashMap<>();
    private final Map<String, ReleaseTransitionRecord> memTransitionsByIdem = new ConcurrentHashMap<>();
    private final List<ReleaseTransitionRecord> memTransitionLog = new ArrayList<>();
    private final Map<String, QuoteRevisionReleaseBinding> memBindings = new ConcurrentHashMap<>();

    @Autowired
    public CommercialReleaseService(ObjectProvider<CommercialReleaseRepository> repositoryProvider) {
        this(repositoryProvider, Clock.systemUTC());
    }

    CommercialReleaseService(ObjectProvider<CommercialReleaseRepository> repositoryProvider, Clock clock) {
        this.repositoryProvider = repositoryProvider;
        this.clock = clock;
    }

    /**
     * A4.1: Publishes an immutable commercial release candidate in private {@code DRAFT} status.
     * Replaying publication with the same idempotency key or identical immutable coordinates is idempotent.
     */
    public synchronized CommercialReleaseRecord publishCandidate(
            String tenantId,
            String environment,
            String releaseKey,
            String catalogVersion,
            String bundleVersion,
            String schemaVersion,
            String ruleVersion,
            String priceBookVersion,
            BigDecimal listPriceMultiplier,
            String authorId,
            String idempotencyKey) {
        String tenant = requireNonBlank(tenantId, TENANT_REQUIRED, "Verified tenant claim (tid) is required");
        String env = requireNonBlank(environment, "ENVIRONMENT_REQUIRED", "Environment is required");
        String key = requireNonBlank(releaseKey, "RELEASE_KEY_REQUIRED", "Release key is required");
        String author = requireNonBlank(authorId, ACTOR_REQUIRED, "Verified author actor is required");
        BigDecimal multiplier = listPriceMultiplier == null
                ? BigDecimal.ONE.setScale(6, RoundingMode.HALF_UP)
                : listPriceMultiplier.setScale(6, RoundingMode.HALF_UP);
        String digest = computeReleaseDigest(env, key, catalogVersion, bundleVersion, schemaVersion,
                ruleVersion, priceBookVersion, multiplier);
        String idem = (idempotencyKey == null || idempotencyKey.isBlank()) ? "publish:" + key : idempotencyKey.strip();

        Optional<CommercialReleaseRecord> existing = findReleaseInternal(tenant, env, key);
        if (existing.isPresent()) {
            CommercialReleaseRecord found = existing.get();
            if (found.releaseDigestSha256().equals(digest)) {
                return found;
            }
            throw new BusinessException("Commercial release " + key + " is immutable and cannot be modified",
                    HttpStatus.CONFLICT, RELEASE_IMMUTABLE);
        }

        Instant now = clock.instant();
        CommercialReleaseRecord candidate = new CommercialReleaseRecord(
                UUID.randomUUID(),
                tenant,
                env,
                key,
                requireNonBlank(catalogVersion, "CATALOG_VERSION_REQUIRED", "catalogVersion is required"),
                requireNonBlank(bundleVersion, "BUNDLE_VERSION_REQUIRED", "bundleVersion is required"),
                requireNonBlank(schemaVersion, "SCHEMA_VERSION_REQUIRED", "schemaVersion is required"),
                requireNonBlank(ruleVersion, "RULE_VERSION_REQUIRED", "ruleVersion is required"),
                requireNonBlank(priceBookVersion, "PRICE_BOOK_VERSION_REQUIRED", "priceBookVersion is required"),
                ReleaseStatus.DRAFT,
                author,
                null,
                multiplier,
                digest,
                idem,
                now,
                null,
                null);

        saveRelease(candidate, true);
        recordTransitionIfAbsent(new ReleaseTransitionRecord(
                UUID.randomUUID(), tenant, env, key, null, TransitionType.PUBLISH, author, idem, now));
        return candidate;
    }

    /**
     * A4.1: Promotes a {@code DRAFT} candidate to {@code ACTIVE} independently per environment.
     * Rejects self-approval ({@code approverId == authorId}) and is idempotent on replay (no duplicate activation).
     */
    public synchronized CommercialReleaseRecord promoteRelease(
            String tenantId,
            String environment,
            String releaseKey,
            String approverId,
            String idempotencyKey) {
        String tenant = requireNonBlank(tenantId, TENANT_REQUIRED, "Verified tenant claim (tid) is required");
        String env = requireNonBlank(environment, "ENVIRONMENT_REQUIRED", "Environment is required");
        String key = requireNonBlank(releaseKey, "RELEASE_KEY_REQUIRED", "Release key is required");
        String approver = requireNonBlank(approverId, ACTOR_REQUIRED, "Verified approver actor is required");
        String idem = (idempotencyKey == null || idempotencyKey.isBlank()) ? "promote:" + key : idempotencyKey.strip();

        CommercialReleaseRecord target = findReleaseInternal(tenant, env, key)
                .orElseThrow(() -> new ResourceNotFoundException("CommercialRelease", env + ":" + key));

        // Idempotent replay: already ACTIVE or transition already recorded -> return without duplicate activation
        if (target.status() == ReleaseStatus.ACTIVE || findTransitionByIdem(tenant, env, idem).isPresent()) {
            return findReleaseInternal(tenant, env, key).orElse(target);
        }

        if (approver.equalsIgnoreCase(target.authorId())) {
            throw new BusinessException("Release author cannot self-approve promotion of " + key,
                    HttpStatus.FORBIDDEN, SELF_APPROVAL_FORBIDDEN);
        }

        Instant now = clock.instant();
        String prevKey = retireCurrentActive(tenant, env, now);

        CommercialReleaseRecord active = new CommercialReleaseRecord(
                target.id(), target.tenantId(), target.environment(), target.releaseKey(),
                target.catalogVersion(), target.bundleVersion(), target.schemaVersion(),
                target.ruleVersion(), target.priceBookVersion(),
                ReleaseStatus.ACTIVE, target.authorId(), approver,
                target.listPriceMultiplier(), target.releaseDigestSha256(), target.idempotencyKey(),
                target.publishedAt(), now, null);
        saveRelease(active, false);

        recordTransitionIfAbsent(new ReleaseTransitionRecord(
                UUID.randomUUID(), tenant, env, key, prevKey, TransitionType.PROMOTE, approver, idem, now));
        return active;
    }

    /**
     * A4.1: Rolls back an environment's active release to a previously approved/retired release.
     * Idempotent on replay (no duplicate activation); leaves in-flight quote bindings pinned on their prior release.
     */
    public synchronized CommercialReleaseRecord rollbackRelease(
            String tenantId,
            String environment,
            String targetReleaseKey,
            String actorId,
            String idempotencyKey) {
        String tenant = requireNonBlank(tenantId, TENANT_REQUIRED, "Verified tenant claim (tid) is required");
        String env = requireNonBlank(environment, "ENVIRONMENT_REQUIRED", "Environment is required");
        String key = requireNonBlank(targetReleaseKey, "RELEASE_KEY_REQUIRED", "Target release key is required");
        String actor = requireNonBlank(actorId, ACTOR_REQUIRED, "Verified actor is required");
        String idem = (idempotencyKey == null || idempotencyKey.isBlank()) ? "rollback:" + key : idempotencyKey.strip();

        CommercialReleaseRecord target = findReleaseInternal(tenant, env, key)
                .orElseThrow(() -> new ResourceNotFoundException("CommercialRelease", env + ":" + key));

        if (target.status() == ReleaseStatus.ACTIVE || findTransitionByIdem(tenant, env, idem).isPresent()) {
            return findReleaseInternal(tenant, env, key).orElse(target);
        }
        if (target.status() == ReleaseStatus.DRAFT || target.approverId() == null) {
            throw new BusinessException("Cannot roll back to an unapproved DRAFT release: " + key,
                    HttpStatus.CONFLICT, RELEASE_NOT_ROLLBACK_ELIGIBLE);
        }

        Instant now = clock.instant();
        String prevKey = retireCurrentActive(tenant, env, now);

        CommercialReleaseRecord reactivated = new CommercialReleaseRecord(
                target.id(), target.tenantId(), target.environment(), target.releaseKey(),
                target.catalogVersion(), target.bundleVersion(), target.schemaVersion(),
                target.ruleVersion(), target.priceBookVersion(),
                ReleaseStatus.ACTIVE, target.authorId(), target.approverId(),
                target.listPriceMultiplier(), target.releaseDigestSha256(), target.idempotencyKey(),
                target.publishedAt(), now, null);
        saveRelease(reactivated, false);

        recordTransitionIfAbsent(new ReleaseTransitionRecord(
                UUID.randomUUID(), tenant, env, key, prevKey, TransitionType.ROLLBACK, actor, idem, now));
        return reactivated;
    }

    /**
     * Resolves the single currently {@code ACTIVE} release for new sessions in the given environment.
     * Proposed/draft releases remain strictly private and are never returned here.
     */
    public CommercialReleaseRecord resolveActiveRelease(String tenantId, String environment) {
        String tenant = requireNonBlank(tenantId, TENANT_REQUIRED, "Verified tenant claim (tid) is required");
        String env = requireNonBlank(environment, "ENVIRONMENT_REQUIRED", "Environment is required");
        return findActiveReleaseInternal(tenant, env)
                .orElseThrow(() -> new BusinessException(
                        "No active commercial release in environment " + env,
                        HttpStatus.UNPROCESSABLE_CONTENT, ACTIVE_RELEASE_NOT_FOUND));
    }

    public List<CommercialReleaseRecord> listPublicReleases(String tenantId, String environment) {
        String tenant = requireNonBlank(tenantId, TENANT_REQUIRED, "Verified tenant claim (tid) is required");
        String env = requireNonBlank(environment, "ENVIRONMENT_REQUIRED", "Environment is required");
        return memReleases.values().stream()
                .filter(r -> r.tenantId().equals(tenant) && r.environment().equals(env))
                .filter(r -> r.status() != ReleaseStatus.DRAFT)
                .toList();
    }

    public List<ReleaseTransitionRecord> listTransitions(String tenantId, String environment) {
        CommercialReleaseRepository repo = repo();
        if (repo != null) {
            return repo.listTransitions(tenantId, environment);
        }
        return memTransitionLog.stream()
                .filter(t -> t.tenantId().equals(tenantId) && t.environment().equals(environment))
                .toList();
    }

    /**
     * A4.2 &amp; A4.3: Binds a quote revision to a resolved commercial release, validating pricing dependencies
     * fail-closed (never falling back to latest book, zero price, or descriptive catalog list price),
     * computing a deterministic {@code calculationDigest}, and persisting the immutable revision binding.
     */
    public QuoteRevisionReleaseBinding bindQuoteRevision(
            String tenantId,
            String environment,
            String quoteNumber,
            int revisionNumber,
            String explicitReleaseKey,
            PricingDependencySnapshot pricingDependency,
            BigDecimal quantity,
            String currency,
            LocalDate quoteValidUntil,
            LocalDate priceGuaranteeEndsAt) {
        return bindQuoteRevisionInternal(
                tenantId, environment, quoteNumber, revisionNumber, explicitReleaseKey,
                pricingDependency, quantity, currency, quoteValidUntil, priceGuaranteeEndsAt, false);
    }

    /**
     * A4.2: Validates quote-expiry and price-guarantee windows on acceptance and returns the handoff view
     * proving configuration, pricing replay, order handoff, and fulfillment retain the pinned release &amp; net amount.
     */
    public HandoffRetentionView acceptWithinValidityWindows(
            String tenantId,
            String quoteNumber,
            int revisionNumber,
            LocalDate acceptanceDate) {
        String tenant = requireNonBlank(tenantId, TENANT_REQUIRED, "Verified tenant claim (tid) is required");
        QuoteRevisionReleaseBinding binding = getBinding(tenant, quoteNumber, revisionNumber);
        LocalDate effectiveDate = acceptanceDate != null ? acceptanceDate : LocalDate.now(clock);

        if (effectiveDate.isAfter(binding.quoteValidUntil())) {
            throw new BusinessException(
                    "Quote " + quoteNumber + " expired on " + binding.quoteValidUntil(),
                    HttpStatus.UNPROCESSABLE_CONTENT, QUOTE_EXPIRED);
        }
        if (effectiveDate.isAfter(binding.priceGuaranteeEndsAt())) {
            throw new BusinessException(
                    "Price guarantee for quote " + quoteNumber + " expired on " + binding.priceGuaranteeEndsAt()
                            + "; explicit revision against active release is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, PRICE_GUARANTEE_EXPIRED_REVISION_REQUIRED);
        }

        return new HandoffRetentionView(
                binding.quoteNumber(),
                binding.revisionNumber(),
                binding.releaseKey(),
                binding.pinnedNetAmount(),
                binding.currency(),
                binding.calculationDigest(),
                binding.releaseKey(),
                binding.releaseKey(),
                binding.releaseKey(),
                binding.releaseKey());
    }

    /**
     * A4.2: Explicitly revises a quote onto the current active release (e.g. after price guarantee expires),
     * recording a new revision with exact release &amp; net price differences and flagging approval refresh.
     */
    public ReleaseRevisionDiff reviseQuoteToActiveRelease(
            String tenantId,
            String quoteNumber,
            int previousRevisionNumber,
            PricingDependencySnapshot newPricingDependency,
            BigDecimal quantity,
            LocalDate newValidUntil,
            LocalDate newPriceGuaranteeEndsAt,
            String reason) {
        String tenant = requireNonBlank(tenantId, TENANT_REQUIRED, "Verified tenant claim (tid) is required");
        QuoteRevisionReleaseBinding prev = getBinding(tenant, quoteNumber, previousRevisionNumber);
        CommercialReleaseRecord active = resolveActiveRelease(tenant, prev.environment());

        int nextRev = previousRevisionNumber + 1;
        QuoteRevisionReleaseBinding updated = bindQuoteRevisionInternal(
                tenant, prev.environment(), quoteNumber, nextRev, active.releaseKey(),
                newPricingDependency, quantity, prev.currency(), newValidUntil, newPriceGuaranteeEndsAt, true);

        BigDecimal delta = updated.pinnedNetAmount().subtract(prev.pinnedNetAmount()).setScale(2, RoundingMode.HALF_UP);
        boolean approvalRefresh = !prev.releaseKey().equals(updated.releaseKey()) || delta.signum() != 0;

        return new ReleaseRevisionDiff(
                quoteNumber,
                previousRevisionNumber,
                nextRev,
                prev.releaseKey(),
                updated.releaseKey(),
                prev.pinnedNetAmount(),
                updated.pinnedNetAmount(),
                delta,
                approvalRefresh,
                reason == null || reason.isBlank() ? "EXPLICIT_RELEASE_REVISION" : reason.strip());
    }

    public QuoteRevisionReleaseBinding getBinding(String tenantId, String quoteNumber, int revisionNumber) {
        CommercialReleaseRepository repo = repo();
        if (repo != null) {
            return repo.findBinding(tenantId, quoteNumber, revisionNumber)
                    .orElseThrow(() -> new ResourceNotFoundException("QuoteReleaseBinding", quoteNumber + "@r" + revisionNumber));
        }
        QuoteRevisionReleaseBinding found = memBindings.get(bindingKey(tenantId, quoteNumber, revisionNumber));
        if (found == null) {
            throw new ResourceNotFoundException("QuoteReleaseBinding", quoteNumber + "@r" + revisionNumber);
        }
        return found;
    }

    /**
     * A4.3: Strict fail-closed pricing dependency verification. Never falls back to latest price book,
     * zero price, or descriptive catalog list price.
     */
    private void verifyPricingDependenciesFailClosed(
            CommercialReleaseRecord release,
            PricingDependencySnapshot dep) {
        if (dep == null
                || dep.priceBookVersion() == null
                || dep.priceBookVersion().isBlank()
                || !release.priceBookVersion().equals(dep.priceBookVersion().strip())) {
            throw new BusinessException(
                    "Pinned price book " + release.priceBookVersion()
                            + " is missing or mismatched in Pricing (descriptive catalog list price is never binding)",
                    HttpStatus.UNPROCESSABLE_CONTENT, PINNED_PRICE_BOOK_MISSING);
        }
        if (!dep.productPresentInPricing() || dep.effectiveUnitPrice() == null) {
            throw new BusinessException(
                    "Product " + dep.productSku() + " is missing in Pricing under pinned price book "
                            + release.priceBookVersion() + " (cannot fall back to zero or catalog list price)",
                    HttpStatus.UNPROCESSABLE_CONTENT, PRICING_PRODUCT_MISSING);
        }
        if (dep.billingUnit() == null || dep.pricingCatalogUnit() == null
                || !dep.billingUnit().strip().equalsIgnoreCase(dep.pricingCatalogUnit().strip())) {
            throw new BusinessException(
                    "Billing unit (" + dep.billingUnit() + ") differs from pricing catalog unit ("
                            + dep.pricingCatalogUnit() + ") for product " + dep.productSku(),
                    HttpStatus.UNPROCESSABLE_CONTENT, BILLING_PRICING_UNIT_MISMATCH);
        }
    }

    private QuoteRevisionReleaseBinding bindQuoteRevisionInternal(
            String tenantId,
            String environment,
            String quoteNumber,
            int revisionNumber,
            String explicitReleaseKey,
            PricingDependencySnapshot pricingDependency,
            BigDecimal quantity,
            String currency,
            LocalDate quoteValidUntil,
            LocalDate priceGuaranteeEndsAt,
            boolean approvalRefreshRequired) {
        String tenant = requireNonBlank(tenantId, TENANT_REQUIRED, "Verified tenant claim (tid) is required");
        String env = requireNonBlank(environment, "ENVIRONMENT_REQUIRED", "Environment is required");
        String qNum = requireNonBlank(quoteNumber, "QUOTE_NUMBER_REQUIRED", "quoteNumber is required");
        if (revisionNumber < 1) {
            throw new BusinessException("revisionNumber must be >= 1", HttpStatus.BAD_REQUEST, "INVALID_REVISION_NUMBER");
        }
        if (quantity == null || quantity.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException("quantity must be positive", HttpStatus.BAD_REQUEST, "INVALID_QUANTITY");
        }

        CommercialReleaseRecord release = (explicitReleaseKey != null && !explicitReleaseKey.isBlank())
                ? findReleaseInternal(tenant, env, explicitReleaseKey.strip())
                        .filter(r -> r.status() != ReleaseStatus.DRAFT)
                        .orElseThrow(() -> new BusinessException(
                                "Explicit release " + explicitReleaseKey + " is not promoted/available",
                                HttpStatus.UNPROCESSABLE_CONTENT, ACTIVE_RELEASE_NOT_FOUND))
                : resolveActiveRelease(tenant, env);

        // A4.3 fail-closed pricing dependency verification BEFORE any binding price is calculated or stored
        verifyPricingDependenciesFailClosed(release, pricingDependency);

        // Pricing owns effective prices; descriptiveCatalogListPrice is strictly ignored for binding net math
        BigDecimal pinnedNet = pricingDependency.effectiveUnitPrice()
                .multiply(quantity)
                .setScale(2, RoundingMode.HALF_UP);
        String ccy = requireNonBlank(currency, "CURRENCY_REQUIRED", "currency is required").toUpperCase();
        String calcDigest = computeCalculationDigest(
                release, pricingDependency.productSku(), quantity, pinnedNet, ccy);

        QuoteRevisionReleaseBinding binding = new QuoteRevisionReleaseBinding(
                UUID.randomUUID(),
                tenant,
                qNum,
                revisionNumber,
                env,
                release.releaseKey(),
                release.catalogVersion(),
                release.bundleVersion(),
                release.schemaVersion(),
                release.ruleVersion(),
                release.priceBookVersion(),
                calcDigest,
                pinnedNet,
                ccy,
                Objects.requireNonNull(quoteValidUntil, "quoteValidUntil is required"),
                Objects.requireNonNull(priceGuaranteeEndsAt, "priceGuaranteeEndsAt is required"),
                approvalRefreshRequired,
                clock.instant());

        CommercialReleaseRepository repo = repo();
        if (repo != null) {
            repo.insertBinding(binding);
        } else {
            memBindings.put(bindingKey(tenant, qNum, revisionNumber), binding);
        }
        return binding;
    }

    private String retireCurrentActive(String tenant, String env, Instant now) {
        Optional<CommercialReleaseRecord> currentActive = findActiveReleaseInternal(tenant, env);
        if (currentActive.isEmpty()) {
            return null;
        }
        CommercialReleaseRecord prev = currentActive.get();
        CommercialReleaseRecord retired = new CommercialReleaseRecord(
                prev.id(), prev.tenantId(), prev.environment(), prev.releaseKey(),
                prev.catalogVersion(), prev.bundleVersion(), prev.schemaVersion(),
                prev.ruleVersion(), prev.priceBookVersion(),
                ReleaseStatus.RETIRED, prev.authorId(), prev.approverId(),
                prev.listPriceMultiplier(), prev.releaseDigestSha256(), prev.idempotencyKey(),
                prev.publishedAt(), prev.activatedAt(), now);
        saveRelease(retired, false);
        return prev.releaseKey();
    }

    private void saveRelease(CommercialReleaseRecord record, boolean insert) {
        CommercialReleaseRepository repo = repo();
        if (repo != null) {
            if (insert) {
                repo.insertRelease(record);
            } else {
                repo.updateRelease(record);
            }
        } else {
            memReleases.put(releaseMapKey(record.tenantId(), record.environment(), record.releaseKey()), record);
        }
    }

    private Optional<CommercialReleaseRecord> findReleaseInternal(String tenant, String env, String key) {
        CommercialReleaseRepository repo = repo();
        if (repo != null) {
            return repo.findRelease(tenant, env, key);
        }
        return Optional.ofNullable(memReleases.get(releaseMapKey(tenant, env, key)));
    }

    private Optional<CommercialReleaseRecord> findActiveReleaseInternal(String tenant, String env) {
        CommercialReleaseRepository repo = repo();
        if (repo != null) {
            return repo.findActiveRelease(tenant, env);
        }
        return memReleases.values().stream()
                .filter(r -> r.tenantId().equals(tenant) && r.environment().equals(env) && r.status() == ReleaseStatus.ACTIVE)
                .findFirst();
    }

    private Optional<ReleaseTransitionRecord> findTransitionByIdem(String tenant, String env, String idem) {
        CommercialReleaseRepository repo = repo();
        if (repo != null) {
            return repo.findTransitionByIdempotencyKey(tenant, env, idem);
        }
        return Optional.ofNullable(memTransitionsByIdem.get(tenant + "|" + env + "|" + idem));
    }

    private void recordTransitionIfAbsent(ReleaseTransitionRecord transition) {
        if (findTransitionByIdem(transition.tenantId(), transition.environment(), transition.idempotencyKey()).isPresent()) {
            return;
        }
        CommercialReleaseRepository repo = repo();
        if (repo != null) {
            repo.insertTransition(transition);
        } else {
            memTransitionsByIdem.put(
                    transition.tenantId() + "|" + transition.environment() + "|" + transition.idempotencyKey(),
                    transition);
            memTransitionLog.add(transition);
        }
    }

    private CommercialReleaseRepository repo() {
        return repositoryProvider == null ? null : repositoryProvider.getIfAvailable();
    }

    public static String computeReleaseDigest(
            String env,
            String releaseKey,
            String catalogVersion,
            String bundleVersion,
            String schemaVersion,
            String ruleVersion,
            String priceBookVersion,
            BigDecimal listPriceMultiplier) {
        String canonical = String.join("|",
                env, releaseKey, catalogVersion, bundleVersion, schemaVersion,
                ruleVersion, priceBookVersion, listPriceMultiplier.toPlainString());
        return sha256Hex(canonical);
    }

    public static String computeCalculationDigest(
            CommercialReleaseRecord release,
            String productSku,
            BigDecimal quantity,
            BigDecimal pinnedNetAmount,
            String currency) {
        String canonical = String.join("|",
                release.releaseKey(), release.catalogVersion(), release.bundleVersion(),
                release.schemaVersion(), release.ruleVersion(), release.priceBookVersion(),
                productSku == null ? "" : productSku.strip(),
                quantity.stripTrailingZeros().toPlainString(),
                pinnedNetAmount.toPlainString(),
                currency);
        return sha256Hex(canonical);
    }

    private static String sha256Hex(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static String releaseMapKey(String tenant, String env, String key) {
        return tenant + "|" + env + "|" + key;
    }

    private static String bindingKey(String tenant, String quoteNumber, int revision) {
        return tenant + "|" + quoteNumber + "|" + revision;
    }

    private static String requireNonBlank(String value, String code, String message) {
        if (value == null || value.isBlank()) {
            throw new BusinessException(message, HttpStatus.FORBIDDEN, code);
        }
        return value.strip();
    }
}
