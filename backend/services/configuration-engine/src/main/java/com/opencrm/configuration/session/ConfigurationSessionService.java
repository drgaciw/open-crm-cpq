package com.opencrm.configuration.session;

import com.opencrm.common.configuration.ConfigurationValidityAuthority;
import com.opencrm.common.dto.ConfigurationValidationResult;
import com.opencrm.common.dto.ConfigurationViolation;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.EventCorrelation;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.ConfigurationCommittedEvent;
import com.opencrm.common.event.dto.ConfigurationFrozenEvent;
import com.opencrm.common.event.dto.ConfigurationSessionStartedEvent;
import com.opencrm.common.event.dto.OptionSelectedEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.configuration.constraint.ConstraintSolver;
import com.opencrm.configuration.dto.ConfigurationComparisonDto;
import com.opencrm.configuration.dto.ConfigurationDriftDto;
import com.opencrm.configuration.dto.ConfigurationSessionDto;
import com.opencrm.configuration.dto.SkippedDefaultDto;
import com.opencrm.configuration.hash.ConfigurationHasher;
import com.opencrm.configuration.mapper.ConfigurationSessionMapper;
import com.opencrm.configuration.model.ConfigurationModel;
import com.opencrm.configuration.model.ConfigurationModelCache;
import com.opencrm.configuration.model.ConfigurationModelCompiler;
import com.opencrm.configuration.product.ProductOwnershipClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Service layer for configuration session management.
 * Ensures only valid configuration combinations pass to pricing/quote flows.
 * Public API returns {@link ConfigurationSessionDto} only.
 */
@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class ConfigurationSessionService {

    private final ConfigurationSessionRepository sessionRepository;
    private final ConstraintSolver constraintSolver;
    private final OutboxEventPublisher outboxEventPublisher;
    private final ConfigurationModelCache configurationModelCache;
    private final ConfigurationModelCompiler configurationModelCompiler;
    private final ConfigurationSessionMapper sessionMapper;
    private final ProductOwnershipClient productOwnership;

    /**
     * Backward-compatible shorthand for a product-only start with no catalog version pin.
     * Delegates to {@link #create(String, String, String, String)} (DRG-424 StartSession).
     */
    public ConfigurationSessionDto create(String productId, String userId) {
        return create(productId, null, null, userId);
    }

    /**
     * StartSession (DRG-424 / BC-02-01): opens a configuration session against a catalog version and a
     * product or a bundle, so a seller can build a solution incrementally via the existing selection
     * endpoints. Records the catalog version as given (prefer PublishCatalog {@code versionId} from DRG-421;
     * callers may resolve it via product-service {@code GET /api/v1/catalog/versions/{versionId}/pin}),
     * the compiled rule-set version in effect, and the caller's tenant. Emits {@code SessionStarted}.
     */
    public ConfigurationSessionDto create(String productId, String bundleId, String catalogVersion, String userId) {
        String tenantId = requireCallerTenant("A tenant-scoped caller is required to start a configuration session");
        // DRG-985: a blank id counts as absent everywhere, so it is saved as null and never used as a model key.
        productId = blankToNull(productId);
        bundleId = blankToNull(bundleId);
        validateProductOrBundle(productId, bundleId);
        if (productId != null) {
            // DRG-982: the product must be visible to the caller's tenant (404 otherwise), before any compile or save.
            productOwnership.requireVisibleToCaller(productId);
        } else {
            // DRG-984: likewise for a bundle subject (validateProductOrBundle guarantees exactly one is set).
            productOwnership.requireBundleVisibleToCaller(bundleId);
        }
        log.debug("Starting configuration session for product: {}, bundle: {}, catalogVersion: {}, user: {}",
                productId, bundleId, catalogVersion, userId);

        Instant startedAt = Instant.now();
        String ruleSetVersion = resolveRuleSetVersion(productId, bundleId);

        ConfigurationSession session = ConfigurationSession.builder()
                .productId(productId)
                .bundleId(bundleId)
                .catalogVersion(catalogVersion)
                .ruleSetVersion(ruleSetVersion)
                .tenantId(tenantId)
                .userId(userId)
                .status(ConfigurationStatus.IN_PROGRESS)
                .valid(false)
                .expiresAt(startedAt.plusSeconds(3600)) // 1 hour expiry
                .build();

        ConfigurationSession saved = sessionRepository.save(session);
        log.info("Started configuration session ID: {}", saved.getId());
        publishSessionStarted(saved, startedAt);
        return sessionMapper.toDto(saved);
    }

    private static void validateProductOrBundle(String productId, String bundleId) {
        boolean hasProduct = productId != null && !productId.isBlank();
        boolean hasBundle = bundleId != null && !bundleId.isBlank();
        if (hasProduct == hasBundle) {
            throw new BusinessException(
                    "Exactly one of productId or bundleId is required to start a configuration session",
                    "CONFIGURATION_SESSION_SUBJECT_REQUIRED");
        }
    }

    private String resolveRuleSetVersion(String productId, String bundleId) {
        ConfigurationModel model = configurationModelCache.getOrCompile(
                subjectId(productId, bundleId), configurationModelCompiler);
        return model.schemaVersion();
    }

    /**
     * The session's catalog subject for model compilation: {@code productId} when present, else
     * {@code bundleId}. {@link ConfigurationModelCache} is keyed by a {@link java.util.concurrent.ConcurrentHashMap},
     * which rejects a null key, so this must never be called with both null (DRG-424: {@link #validateProductOrBundle}
     * guarantees exactly one is set before a session exists).
     */
    private static String subjectId(String productId, String bundleId) {
        // DRG-985: a blank productId (e.g. on a row saved before create normalised it) falls back to the bundle.
        return productId != null && !productId.isBlank() ? productId : bundleId;
    }

    private static String blankToNull(String id) {
        return id == null || id.isBlank() ? null : id;
    }

    private void publishSessionStarted(ConfigurationSession session, Instant startedAt) {
        ConfigurationSessionStartedEvent event = ConfigurationSessionStartedEvent.v1(
                String.valueOf(session.getId()),
                session.getProductId(),
                session.getBundleId(),
                session.getCatalogVersion(),
                session.getRuleSetVersion(),
                session.getTenantId(),
                session.getUserId(),
                startedAt,
                ConfigurationSessionStartedEvent.CorrelationSnapshot.builder()
                        .correlationId(UUID.randomUUID().toString())
                        .causationId("start-configuration-session")
                        .sourceService(ConfigurationValidityAuthority.OWNER_SERVICE)
                        .build()
        );
        ConfigurationSessionStartedEvent.CorrelationSnapshot correlation = event.getCorrelation();
        try (EventCorrelation.Scope _ =
                     EventCorrelation.begin(correlation.getCorrelationId(), correlation.getCausationId())) {
            outboxEventPublisher.publish(
                    "ConfigurationSession",
                    String.valueOf(session.getId()),
                    EventContractRegistry.CONFIGURATION_SESSION_STARTED_V1,
                    event
            );
        }
    }

    /**
     * GetSessionState (DRG-424 / BC-02-01): current selections, open violations, and available options,
     * computed live from the session's selections. {@code openViolations}/{@code availableOptionIds} are
     * not persisted — they reflect this moment's rule evaluation, not the last-saved snapshot.
     */
    @Transactional(readOnly = true)
    public ConfigurationSessionDto getById(Long id) {
        ConfigurationSession session = findEntityById(id);
        ConfigurationSessionDto dto = sessionMapper.toDto(session);
        ConfigurationValidationResult result = constraintSolver.evaluate(session);
        dto.setOpenViolations(result == null ? List.of() : result.getViolations());
        dto.setAvailableOptionIds(constraintSolver.availableOptionIds(session));
        return dto;
    }

    @Transactional(readOnly = true)
    public List<ConfigurationSessionDto> getByUserAndStatus(String userId, ConfigurationStatus status) {
        return sessionMapper.toDtoList(sessionRepository.findByUserIdAndStatus(userId, status));
    }

    /**
     * SelectOption (DRG-425 / BC-02-02): sets {@code optionKey} to {@code optionValue} (replacing any previous value),
     * re-evaluates the rules and returns the validation verdict: open violations, the available options and what the
     * change made newly available or unavailable. Emits {@code OptionSelected} (action SELECTED) in the same
     * transaction when the selection actually changed.
     */
    public ConfigurationSessionDto addSelection(Long sessionId, String optionKey, String optionValue) {
        ConfigurationSession session = findEntityById(sessionId);
        ensureSelectable(session);

        List<Long> availableBefore = constraintSolver.availableOptionIds(session);
        String previousValue = session.getSelections().get(optionKey);
        boolean changed = !session.getSelections().containsKey(optionKey)
                || !Objects.equals(previousValue, optionValue);
        session.addSelection(optionKey, optionValue);
        return applySelectionChange(session, availableBefore, changed, OptionSelectedEvent.ACTION_SELECTED,
                optionKey, optionValue, previousValue);
    }

    /**
     * DeselectOption (DRG-425 / BC-02-02): removes {@code optionKey}, re-evaluates and returns the same verdict as
     * {@link #addSelection}. Emits {@code OptionSelected} (action DESELECTED) when an option was actually removed.
     */
    public ConfigurationSessionDto removeSelection(Long sessionId, String optionKey) {
        ConfigurationSession session = findEntityById(sessionId);
        ensureSelectable(session);

        List<Long> availableBefore = constraintSolver.availableOptionIds(session);
        boolean changed = session.getSelections().containsKey(optionKey);
        String previousValue = session.getSelections().get(optionKey);
        session.removeSelection(optionKey);
        return applySelectionChange(session, availableBefore, changed, OptionSelectedEvent.ACTION_DESELECTED,
                optionKey, null, previousValue);
    }

    /**
     * ApplyDefaults (DRG-427 / BC-02-04): fills the session with the targets of its active DEFAULT rules, skipping any
     * that would introduce a hard constraint violation, and marks each as defaulted. Emits {@code OptionSelected}
     * (SELECTED) per added default in the same transaction. Same tenant rule as SelectOption.
     */
    public ConfigurationSessionDto applyDefaults(Long sessionId) {
        ConfigurationSession session = findEntityById(sessionId);
        ensureSelectable(session);

        ConstraintSolver.DefaultsResult outcome = constraintSolver.defaultSelections(session);
        Map<String, String> defaults = outcome.applied();
        defaults.forEach(session::addDefaultedSelection);
        ConfigurationValidationResult result = constraintSolver.evaluate(session);
        applyConstraintResult(session, result);
        ConfigurationSession saved = sessionRepository.save(session);
        defaults.forEach((key, value) ->
                publishOptionSelected(saved, OptionSelectedEvent.ACTION_SELECTED, key, value, null));

        ConfigurationSessionDto dto = sessionMapper.toDto(saved);
        dto.setOpenViolations(result.getViolations() == null ? List.of() : result.getViolations());
        dto.setAvailableOptionIds(constraintSolver.availableOptionIds(saved));
        dto.setSkippedDefaults(outcome.skipped().stream()
                .map(k -> new SkippedDefaultDto(k.ruleId(), k.sourceProductId(), k.targetProductId(), k.reason().name(),
                        k.source().name(), k.blockedByProductId()))
                .toList());
        dto.setDefaultsTruncated(outcome.truncated());
        return dto;
    }

    private static void ensureSelectable(ConfigurationSession session) {
        ensureNotFrozen(session);
        if (session.getStatus() != ConfigurationStatus.IN_PROGRESS) {
            throw new IllegalStateException("Cannot modify a session that is not IN_PROGRESS");
        }
    }

    private ConfigurationSessionDto applySelectionChange(
            ConfigurationSession session,
            List<Long> availableBefore,
            boolean changed,
            String action,
            String optionKey,
            String optionValue,
            String previousValue) {
        ConfigurationValidationResult result = constraintSolver.evaluate(session);
        applyConstraintResult(session, result);
        ConfigurationSession saved = sessionRepository.save(session);
        if (changed) {
            publishOptionSelected(saved, action, optionKey, optionValue, previousValue);
        }

        List<Long> availableAfter = constraintSolver.availableOptionIds(saved);
        ConstraintSolver.AvailabilityDiff diff =
                ConstraintSolver.availabilityDiff(availableBefore, availableAfter, saved);
        ConfigurationSessionDto dto = sessionMapper.toDto(saved);
        dto.setOpenViolations(result.getViolations() == null ? List.of() : result.getViolations());
        dto.setAvailableOptionIds(availableAfter);
        dto.setNewlyAvailableOptionIds(diff.newlyAvailableOptionIds());
        dto.setNewlyUnavailableOptionIds(diff.newlyUnavailableOptionIds());
        return dto;
    }

    private void publishOptionSelected(
            ConfigurationSession session, String action, String optionKey, String optionValue, String previousValue) {
        OptionSelectedEvent event = OptionSelectedEvent.v1(
                String.valueOf(session.getId()),
                session.getProductId(),
                session.getBundleId(),
                session.getCatalogVersion(),
                session.getRuleSetVersion(),
                session.getTenantId(),
                session.getUserId(),
                action,
                optionKey,
                optionValue,
                previousValue,
                session.isValid(),
                Instant.now(),
                OptionSelectedEvent.CorrelationSnapshot.builder()
                        .correlationId(UUID.randomUUID().toString())
                        .causationId(OptionSelectedEvent.ACTION_DESELECTED.equals(action)
                                ? "deselect-option" : "select-option")
                        .sourceService(ConfigurationValidityAuthority.OWNER_SERVICE)
                        .build()
        );
        // ADR-018 D4: the envelope headers carry the same correlation as the payload's snapshot.
        OptionSelectedEvent.CorrelationSnapshot correlation = event.getCorrelation();
        try (EventCorrelation.Scope _ =
                     EventCorrelation.begin(correlation.getCorrelationId(), correlation.getCausationId())) {
            outboxEventPublisher.publish(
                    "ConfigurationSession",
                    String.valueOf(session.getId()),
                    EventContractRegistry.CONFIGURATION_OPTION_SELECTED_V1,
                    event
            );
        }
    }

    /**
     * ValidateConfiguration (DRG-428 / BC-02-05 AC1): re-evaluates the session's current selections.
     * Rejected once the configuration is frozen — a frozen configuration's validity is fixed at the
     * moment it was frozen and must not be recomputed in place.
     */
    public ConfigurationSessionDto validate(Long sessionId) {
        ConfigurationSession session = findEntityById(sessionId);
        ensureNotFrozen(session);
        configurationModelCache.getOrCompile(
                subjectId(session.getProductId(), session.getBundleId()), configurationModelCompiler);
        applyConstraintResult(session, constraintSolver.evaluate(session));
        return sessionMapper.toDto(sessionRepository.save(session));
    }

    /**
     * "Frozen items reject mutation" (DRG-428 AC2): once {@link ConfigurationStatus#FROZEN}, a session
     * accepts no further change, mirroring pricebook-service's {@code ensureNotPublished} idiom.
     */
    private static void ensureNotFrozen(ConfigurationSession session) {
        if (session.getStatus() == ConfigurationStatus.FROZEN) {
            throw new BusinessException(
                    "Frozen configurations are immutable",
                    HttpStatus.CONFLICT,
                    "CONFIGURATION_FROZEN_IMMUTABLE");
        }
    }

    /**
     * Hard failures block {@code valid}; soft RECOMMENDS still land in {@code validationErrors}
     * without blocking complete.
     */
    private static void applyConstraintResult(ConfigurationSession session, ConfigurationValidationResult result) {
        List<String> messages = ConstraintSolver.allViolationMessages(result);
        if (result.isValid()) {
            session.setValid(true);
            session.setValidationErrors(messages.isEmpty() ? null : String.join("; ", messages));
        } else {
            session.markAsInvalid(messages.isEmpty() ? "Configuration is invalid" : String.join("; ", messages));
        }
    }

    /**
     * A bundle-started session cannot be completed yet (DRG-424 follow-up). Bundle support today is a
     * shell — StartSession/GetSessionState only; there is no bundle-item expansion anywhere in this
     * service ({@link ConstraintSolver} and {@link ConfigurationModelCompiler} treat {@code bundleId} as
     * an opaque subject id, nothing more) — and {@link ConfigurationCommittedEvent} has no
     * {@code bundleId} field and, as of DRG-424, no live consumer that would need one. Completing a
     * bundle session would publish an event with {@code productId=null} and no bundle identity at all:
     * an ambiguous, half-built event for a feature that is not otherwise wired. Reject it here instead
     * of guessing at a committed-bundle event shape; define that shape (most likely adding a nullable,
     * mutually-exclusive {@code bundleId} to {@code ConfigurationCommittedEvent}, mirroring StartSession)
     * when bundle-item expansion actually lands.
     */
    public ConfigurationSessionDto complete(Long sessionId) {
        ConfigurationSession session = findEntityById(sessionId);
        ensureNotFrozen(session);
        if (session.getBundleId() != null) {
            throw new BusinessException(
                    "Completing a session started against a bundle is not supported yet; "
                            + "bundle sessions can be built incrementally and cancelled, but not completed",
                    HttpStatus.CONFLICT,
                    "CONFIGURATION_SESSION_BUNDLE_COMPLETE_UNSUPPORTED");
        }
        session.complete(); // Throws if not valid
        ConfigurationSession saved = sessionRepository.save(session);
        publishConfigurationCommitted(saved);
        return sessionMapper.toDto(saved);
    }

    private void publishConfigurationCommitted(ConfigurationSession session) {
        ConfigurationModel model = configurationModelCache.getOrCompile(
                subjectId(session.getProductId(), session.getBundleId()),
                configurationModelCompiler
        );
        String committedVersion = model.schemaVersion() + ":" + session.getId();
        ConfigurationCommittedEvent event = ConfigurationCommittedEvent.v1(
                String.valueOf(session.getId()),
                committedVersion,
                session.getProductId(),
                session.getUserId(),
                session.getCompletedAt(),
                Map.copyOf(session.getSelections()),
                ConfigurationCommittedEvent.CorrelationSnapshot.builder()
                        .correlationId(UUID.randomUUID().toString())
                        .causationId("complete-configuration")
                        .sourceService(ConfigurationValidityAuthority.OWNER_SERVICE)
                        .build()
        );
        // ADR-018 D4: the envelope headers carry the same correlation as the payload's snapshot.
        ConfigurationCommittedEvent.CorrelationSnapshot correlation = event.getCorrelation();
        try (EventCorrelation.Scope _ =
                     EventCorrelation.begin(correlation.getCorrelationId(), correlation.getCausationId())) {
            outboxEventPublisher.publish(
                    "ConfigurationSession",
                    String.valueOf(session.getId()),
                    EventContractRegistry.CONFIGURATION_COMMITTED_V1,
                    event
            );
        }
    }

    /**
     * FreezeConfiguration (DRG-428 / BC-02-05): ValidateConfiguration then FreezeConfiguration. Requires
     * a valid, in-progress, non-bundle session; computes the deterministic {@code ConfigurationHash}
     * ({@code ComputeHash}) over the selections plus the {@code catalogVersion}/{@code ruleSetVersion}
     * already pinned on the session at StartSession (DRG-424), makes the session immutable
     * ({@link ConfigurationStatus#FROZEN}), and emits {@code ConfigurationFrozen} carrying that hash so
     * Pricing and Quote can reference this exact configuration.
     *
     * <p>Mirrors {@link #complete(Long)}'s bundle restriction: bundle-item expansion does not exist yet
     * anywhere in this service, so a committed/frozen bundle event would be half-built. Revisit when
     * bundle-item expansion lands.
     */
    public ConfigurationSessionDto freeze(Long sessionId) {
        ConfigurationSession session = findEntityById(sessionId);
        ensureFreezable(session);

        String hash = ConfigurationHasher.compute(
                session.getSelections(), session.getCatalogVersion(), session.getRuleSetVersion());
        session.freeze(hash); // Throws IllegalStateException if not valid.
        ConfigurationSession saved = sessionRepository.save(session);
        publishConfigurationFrozen(saved);
        return sessionMapper.toDto(saved);
    }

    private static void ensureFreezable(ConfigurationSession session) {
        if (session.getBundleId() != null) {
            throw new BusinessException(
                    "Freezing a session started against a bundle is not supported yet; "
                            + "bundle sessions can be built incrementally and cancelled, but not frozen",
                    HttpStatus.CONFLICT,
                    "CONFIGURATION_SESSION_BUNDLE_FREEZE_UNSUPPORTED");
        }
        if (session.getStatus() == ConfigurationStatus.FROZEN) {
            throw new BusinessException(
                    "Configuration is already frozen", HttpStatus.CONFLICT, "CONFIGURATION_ALREADY_FROZEN");
        }
        if (session.getStatus() != ConfigurationStatus.IN_PROGRESS) {
            throw new BusinessException(
                    "Only an in-progress configuration can be frozen",
                    HttpStatus.CONFLICT,
                    "CONFIGURATION_FREEZE_INVALID_STATE");
        }
        // Checked here (not just in ConfigurationSession.freeze()) so an invalid session is rejected
        // before ComputeHash runs — ComputeHash requires a non-null ruleSetVersion, which is only ever
        // absent before StartSession has populated it.
        if (!session.isValid()) {
            throw new IllegalStateException("Cannot freeze invalid configuration");
        }
    }

    private void publishConfigurationFrozen(ConfigurationSession session) {
        ConfigurationFrozenEvent event = ConfigurationFrozenEvent.v1(
                String.valueOf(session.getId()),
                session.getProductId(),
                session.getCatalogVersion(),
                session.getRuleSetVersion(),
                Map.copyOf(session.getSelections()),
                session.getConfigurationHash(),
                session.getUserId(),
                session.getFrozenAt(),
                ConfigurationFrozenEvent.CorrelationSnapshot.builder()
                        .correlationId(UUID.randomUUID().toString())
                        .causationId("freeze-configuration")
                        .sourceService(ConfigurationValidityAuthority.OWNER_SERVICE)
                        .build()
        );
        // ADR-018 D4: the envelope headers carry the same correlation as the payload's snapshot.
        ConfigurationFrozenEvent.CorrelationSnapshot correlation = event.getCorrelation();
        try (EventCorrelation.Scope _ =
                     EventCorrelation.begin(correlation.getCorrelationId(), correlation.getCausationId())) {
            outboxEventPublisher.publish(
                    "ConfigurationSession",
                    String.valueOf(session.getId()),
                    EventContractRegistry.CONFIGURATION_FROZEN_V1,
                    event
            );
        }
    }

    /**
     * ReconfigureFrom (DRG-429 / BC-02-06): starts a new IN_PROGRESS session for {@code userId}, pre-loaded
     * with the selections of the frozen configuration identified by {@code fromHash}, so a seller can amend or
     * renew a previously sold solution.
     *
     * <ul>
     *   <li>AC1: the new session is pinned to the rule set compiled <em>now</em> (not the frozen one) and
     *       validated against it. It is opened even when the carried-over selections no longer validate —
     *       amending a stale configuration is the point — and the response's {@code drift} reports rule-set and
     *       catalog-version changes plus the current violations.</li>
     *   <li>AC3: the frozen source session is never modified, so its hash is retained; the new session records
     *       {@code reconfiguredFromHash}/{@code reconfiguredFromSessionId}.</li>
     * </ul>
     *
     * <p>{@code catalogVersion} is optional; when blank the source's catalog version is carried over. Emits the
     * existing {@code SessionStarted} v1 event unchanged. No {@code ConfigurationInvalidated} event is emitted:
     * event-driven rule invalidation (Kafka S2B-9) is held, so drift is reported synchronously only.
     */
    public ConfigurationSessionDto reconfigureFrom(String fromHash, String catalogVersion, String userId) {
        String callerTenantId = requireCallerTenant();
        ConfigurationSession source = findFrozenByHash(fromHash, callerTenantId);
        Instant startedAt = Instant.now();
        String currentRuleSetVersion = resolveRuleSetVersion(source.getProductId(), source.getBundleId());
        String targetCatalogVersion = catalogVersion == null || catalogVersion.isBlank()
                ? source.getCatalogVersion() : catalogVersion;

        ConfigurationSession session = ConfigurationSession.builder()
                .productId(source.getProductId())
                .bundleId(source.getBundleId())
                .catalogVersion(targetCatalogVersion)
                .ruleSetVersion(currentRuleSetVersion)
                .tenantId(callerTenantId)
                .userId(userId)
                .status(ConfigurationStatus.IN_PROGRESS)
                .selections(new HashMap<>(source.getSelections()))
                .valid(false)
                .expiresAt(startedAt.plusSeconds(3600))
                .reconfiguredFromHash(source.getConfigurationHash())
                .reconfiguredFromSessionId(source.getId())
                .build();

        ConfigurationValidationResult result = constraintSolver.evaluate(session);
        applyConstraintResult(session, result);
        ConfigurationSession saved = sessionRepository.save(session);
        log.info("Reconfigured session ID: {} from frozen hash {} (session {})",
                saved.getId(), source.getConfigurationHash(), source.getId());
        publishSessionStarted(saved, startedAt);

        List<ConfigurationViolation> violations =
                result.getViolations() == null ? List.of() : result.getViolations();
        boolean ruleSetChanged = !Objects.equals(source.getRuleSetVersion(), currentRuleSetVersion);
        boolean catalogChanged = !Objects.equals(source.getCatalogVersion(), targetCatalogVersion);
        ConfigurationSessionDto dto = sessionMapper.toDto(saved);
        dto.setOpenViolations(violations);
        dto.setDrift(ConfigurationDriftDto.builder()
                .drifted(ruleSetChanged || catalogChanged || !saved.isValid())
                .ruleSetChanged(ruleSetChanged)
                .previousRuleSetVersion(source.getRuleSetVersion())
                .currentRuleSetVersion(currentRuleSetVersion)
                .catalogVersionChanged(catalogChanged)
                .previousCatalogVersion(source.getCatalogVersion())
                .currentCatalogVersion(targetCatalogVersion)
                .validAgainstCurrentRules(saved.isValid())
                .violations(violations)
                .build());
        return dto;
    }

    /**
     * CompareConfigurations (DRG-429 / BC-02-06 AC2): the delta between two frozen configurations identified
     * by their hashes — selections added, removed and changed (read from {@code fromHash} to {@code toHash})
     * and catalog-version / rule-set-version differences.
     */
    @Transactional(readOnly = true)
    public ConfigurationComparisonDto compare(String fromHash, String toHash) {
        String callerTenantId = requireCallerTenant();
        ConfigurationSession from = findFrozenByHash(fromHash, callerTenantId);
        ConfigurationSession to = findFrozenByHash(toHash, callerTenantId);
        Map<String, String> fromSelections = from.getSelections();
        Map<String, String> toSelections = to.getSelections();

        Map<String, String> added = new TreeMap<>();
        Map<String, String> removed = new TreeMap<>();
        Map<String, ConfigurationComparisonDto.ValueChange> changed = new TreeMap<>();
        toSelections.forEach((key, value) -> {
            if (!fromSelections.containsKey(key)) {
                added.put(key, value);
            } else if (!Objects.equals(fromSelections.get(key), value)) {
                changed.put(key, new ConfigurationComparisonDto.ValueChange(fromSelections.get(key), value));
            }
        });
        fromSelections.forEach((key, value) -> {
            if (!toSelections.containsKey(key)) {
                removed.put(key, value);
            }
        });
        boolean catalogChanged = !Objects.equals(from.getCatalogVersion(), to.getCatalogVersion());
        boolean ruleSetChanged = !Objects.equals(from.getRuleSetVersion(), to.getRuleSetVersion());

        return ConfigurationComparisonDto.builder()
                .fromHash(from.getConfigurationHash())
                .toHash(to.getConfigurationHash())
                .identical(added.isEmpty() && removed.isEmpty() && changed.isEmpty()
                        && !catalogChanged && !ruleSetChanged)
                .addedSelections(added)
                .removedSelections(removed)
                .changedSelections(changed)
                .catalogVersionChanged(catalogChanged)
                .fromCatalogVersion(from.getCatalogVersion())
                .toCatalogVersion(to.getCatalogVersion())
                .ruleSetChanged(ruleSetChanged)
                .fromRuleSetVersion(from.getRuleSetVersion())
                .toRuleSetVersion(to.getRuleSetVersion())
                .build();
    }

    /** Newest frozen first; ties broken by the higher id, so the pick among duplicate hashes is deterministic. */
    private static final Comparator<ConfigurationSession> NEWEST_FROZEN_FIRST =
            Comparator.comparing((ConfigurationSession configurationSession) -> configurationSession.getFrozenAt(),
                            Comparator.nullsLast(Comparator.reverseOrder()))
                    .thenComparing(configurationSession -> configurationSession.getId(),
                            Comparator.nullsLast(Comparator.reverseOrder()));

    /**
     * The caller's Entra {@code tid}, required for hash lookups (DRG-429). Fails closed: a caller with no
     * tenant (service, dev or anonymous token) would otherwise match every null-tenant frozen row, including
     * rows written before V1_5 recorded a tenant.
     */
    private static String requireCallerTenant() {
        return requireCallerTenant("A tenant-scoped caller is required to look up a frozen configuration by hash");
    }

    private static String requireCallerTenant(String message) {
        String tenantId = ConfigurationSessionTenantResolver.currentTenantId();
        if (tenantId == null) {
            throw new BusinessException(message, HttpStatus.FORBIDDEN, "CONFIGURATION_TENANT_REQUIRED");
        }
        return tenantId;
    }

    /**
     * The caller-tenant's newest frozen session carrying {@code hash} (DRG-429). Equal hashes mean equal
     * selections, catalog version and rule-set version; among duplicates the newest frozen one is linked. A
     * frozen configuration from another tenant, or with no tenant, is reported as not found rather than
     * leaking its selections.
     *
     * <p>DRG-967: deliberately tenant scoped and <em>not</em> owner scoped. Access model is "roles only" (drg ruling,
     * Linear comment on DRG-953, 2026-12-06): everyone signed in to a deployment is trusted at the data level and
     * the role checks on the routes are the control. A frozen configuration is shared within its tenant, so
     * {@code reconfigureFrom} and {@code compare} (the only callers) read any frozen row of the caller's tenant
     * and the route role rules gate who may call them. Do not add an owner filter here without a new ruling.
     */
    private ConfigurationSession findFrozenByHash(String hash, String callerTenantId) {
        return sessionRepository.findByConfigurationHashAndStatus(hash, ConfigurationStatus.FROZEN).stream()
                .filter(candidate -> callerTenantId.equals(candidate.getTenantId()))
                .min(NEWEST_FROZEN_FIRST)
                .orElseThrow(() -> new ResourceNotFoundException("Frozen configuration", hash));
    }

    public ConfigurationSessionDto cancel(Long sessionId) {
        ConfigurationSession session = findEntityById(sessionId);

        if (session.getStatus() == ConfigurationStatus.COMPLETED) {
            throw new IllegalStateException("Cannot cancel a completed session");
        }

        session.setStatus(ConfigurationStatus.CANCELLED);
        return sessionMapper.toDto(sessionRepository.save(session));
    }

    /**
     * The session {@code id}, scoped to the caller's tenant (DRG-950). Same rule as the hash lookups (DRG-429):
     * a caller with no tenant (service, dev or anonymous token) is 403 before any lookup; a session from another
     * tenant, or a legacy session with no tenant, is reported as not found (404) so its existence does not leak.
     */
    private ConfigurationSession findEntityById(Long id) {
        String callerTenantId =
                requireCallerTenant("A tenant-scoped caller is required to access a configuration session");
        return sessionRepository.findById(id)
                .filter(candidate -> callerTenantId.equals(candidate.getTenantId()))
                .orElseThrow(() -> new ResourceNotFoundException("ConfigurationSession", id));
    }
}
