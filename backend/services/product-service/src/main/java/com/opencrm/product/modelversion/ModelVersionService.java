package com.opencrm.product.modelversion;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.ModelVersionCreatedEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.product.catalog.ProductTenantResolver;
import com.opencrm.security.SecurityUtils;
import com.opencrm.security.UserContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * BC-18-01 ModelVersion aggregate (DRG-314; placement is ADR-040, Proposed): CreateModelVersion, TagVersion,
 * ActivateVersion and GetActiveVersion.
 *
 * <p><b>Creation has no HTTP endpoint</b> (DRG-314 P8, P1b option ii). {@link #record} is the application port the
 * artefact owners' event consumers call. Today only the catalog calls it, in process, from the same transaction
 * as PublishCatalog; pricing procedure, rule set and policy wire in later stories.
 *
 * <p><b>Tenancy:</b> every lookup is scoped to the caller's tenant ({@link ProductTenantResolver}); a version of
 * another tenant is reported exactly like a missing one. The role check happens earlier, in the filter chain
 * ({@code ModelVersionWriteAuthorization}), so a caller without the role never reaches the tenant lookup.
 */
@Slf4j
@Service
@Transactional
public class ModelVersionService {

    static final String SEEDED_ENVIRONMENT = "production";
    /** Only {@code production} is seeded; DRG-315 adds sandbox environments without changing the column. */
    static final Set<String> KNOWN_ENVIRONMENTS = Set.of(SEEDED_ENVIRONMENT);

    private static final Pattern CONTENT_HASH = Pattern.compile("^sha256:[0-9a-f]{64}$");
    private static final Pattern TAG = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");
    /**
     * The tag the recorder writes for an owner version (catalog "v7"). Reserved: a manual TagVersion may not claim
     * it, otherwise the owner's next publish would collide on the unique tag and roll back (DRG-314 review, b3).
     */
    static final Pattern SYSTEM_TAG = Pattern.compile("^v\\d+$");
    private static final Pattern ARTEFACT_KEY = Pattern.compile("^[A-Za-z0-9._:-]{1,128}$");
    private static final int MAX_ITEM_ID = 128;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<List<ChangeItem>> CHANGE_SET_TYPE = new TypeReference<>() { };

    private final ModelVersionRepository versions;
    private final ModelVersionTagRepository tags;
    private final ModelVersionActivationRepository activations;
    private final OutboxEventPublisher outboxEventPublisher;

    public ModelVersionService(ModelVersionRepository versions, ModelVersionTagRepository tags,
                               ModelVersionActivationRepository activations,
                               OutboxEventPublisher outboxEventPublisher) {
        this.versions = versions;
        this.tags = tags;
        this.activations = activations;
        this.outboxEventPublisher = outboxEventPublisher;
    }

    /** CreateModelVersion for the caller's tenant. */
    public ModelVersionDto record(RecordModelVersionCommand command) {
        return record(ProductTenantResolver.currentTenantId(), command);
    }

    /**
     * CreateModelVersion for an explicit tenant (an event consumer that carries the tenant in its payload).
     * A second version of the same artefact with the same content hash is a no-op duplicate and returns the
     * existing version (DRG-314 P3): no row, no event.
     */
    public ModelVersionDto record(String tenantId, RecordModelVersionCommand command) {
        requireValid(command);
        List<ChangeItem> changeSet = command.changeSet() == null ? List.of() : command.changeSet();
        validateChangeSet(changeSet);

        var duplicate = versions.findByContent(tenantId, command.artefactType(), command.artefactKey(),
                command.contentHash());
        if (duplicate.isPresent()) {
            return toDto(duplicate.get(), tags.findTagsOf(duplicate.get().getId()));
        }
        if (tags.exists(tenantId, command.artefactType(), command.artefactKey(), command.versionTag())) {
            throw conflict("Version tag '" + command.versionTag() + "' is already used for this artefact");
        }
        boolean hasEarlierVersion = versions.existsForArtefact(tenantId, command.artefactType(),
                command.artefactKey());
        if (changeSet.isEmpty() && hasEarlierVersion) {
            throw new BusinessException("An empty change set is only allowed for the first version of an artefact",
                    HttpStatus.UNPROCESSABLE_CONTENT, "EMPTY_CHANGE_SET");
        }

        String actor = currentActorId();
        Instant createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        ModelVersion saved = versions.save(ModelVersion.builder()
                .createdAt(createdAt)
                .tenantId(tenantId)
                .artefactType(command.artefactType())
                .artefactKey(command.artefactKey())
                .ownerVersionRef(command.ownerVersionRef())
                .contentHash(command.contentHash())
                .versionTag(command.versionTag())
                .changeSet(writeChangeSet(changeSet))
                .changeSummary(command.changeSummary())
                .build());
        tags.save(tagRow(saved, command.versionTag()));

        // The version, its tag and its event commit in one local transaction (ADR-018 outbox).
        outboxEventPublisher.publish(
                "ModelVersion",
                saved.getUuid(),
                EventContractRegistry.MODEL_VERSION_CREATED_V1,
                new ModelVersionCreatedEvent(
                        saved.getUuid(),
                        tenantId,
                        saved.getArtefactType().name(),
                        saved.getArtefactKey(),
                        saved.getOwnerVersionRef(),
                        saved.getContentHash(),
                        saved.getVersionTag(),
                        changeSet.size(),
                        actor,
                        createdAt));
        log.info("Recorded model version {} for {} {} (tag {})", saved.getUuid(), command.artefactType(),
                command.artefactKey(), command.versionTag());
        return toDto(saved, List.of(command.versionTag()));
    }

    /**
     * TagVersion: add one more label to an existing version. Labels are never moved or removed. Tags matching
     * {@code ^v\d+$} are reserved for the recorder and refused with 400 RESERVED_TAG.
     */
    public ModelVersionDto tag(String versionId, String tag) {
        requireTag(tag);
        ModelVersion version = requireOwned(versionId);
        // After the ownership lookup on purpose: a foreign or unknown id stays the 404 whatever the tag is.
        if (SYSTEM_TAG.matcher(tag).matches()) {
            throw new BusinessException("Tag '" + tag + "' matches the reserved system pattern v<number>; "
                    + "system tags are written only when an owner publishes a version",
                    HttpStatus.BAD_REQUEST, "RESERVED_TAG");
        }
        if (tags.exists(version.getTenantId(), version.getArtefactType(), version.getArtefactKey(), tag)) {
            throw conflict("Version tag '" + tag + "' is already used for this artefact");
        }
        tags.save(tagRow(version, tag));
        return toDto(version, tags.findTagsOf(version.getId()));
    }

    /**
     * ActivateVersion: make the version the live one for its artefact in {@code environment}. Appends a history
     * row; it never rewrites an earlier one.
     */
    public ActiveVersionDto activate(String versionId, String environment) {
        requireEnvironment(environment);
        ModelVersion version = requireOwned(versionId);
        ModelVersionActivation saved = activations.save(ModelVersionActivation.builder()
                .createdAt(Instant.now().truncatedTo(ChronoUnit.MICROS))
                .modelVersionId(version.getId())
                .tenantId(version.getTenantId())
                .artefactType(version.getArtefactType())
                .artefactKey(version.getArtefactKey())
                .environment(environment)
                .activatedAt(Instant.now().truncatedTo(ChronoUnit.MICROS))
                .activatedBy(currentActorId())
                .build());
        return new ActiveVersionDto(environment, toDto(version, tags.findTagsOf(version.getId())),
                saved.getActivatedAt(), saved.getActivatedBy());
    }

    /** GetActiveVersion: the version live for the artefact in the environment, or 404. */
    @Transactional(readOnly = true)
    public ActiveVersionDto getActive(ArtefactType artefactType, String artefactKey, String environment) {
        String tenantId = ProductTenantResolver.currentTenantId();
        ModelVersionActivation latest = activations.findLatest(tenantId, artefactType, artefactKey, environment)
                .orElseThrow(() -> new ResourceNotFoundException("Active model version for "
                        + artefactType + " " + artefactKey + " in " + environment));
        ModelVersion version = versions.findById(latest.getModelVersionId())
                .orElseThrow(() -> new ResourceNotFoundException("ModelVersion", latest.getModelVersionId()));
        return new ActiveVersionDto(environment, toDto(version, tags.findTagsOf(version.getId())),
                latest.getActivatedAt(), latest.getActivatedBy());
    }

    @Transactional(readOnly = true)
    public ModelVersionDto get(String versionId) {
        ModelVersion version = requireOwned(versionId);
        return toDto(version, tags.findTagsOf(version.getId()));
    }

    private ModelVersion requireOwned(String versionId) {
        return versions.findOwned(versionId, ProductTenantResolver.currentTenantId())
                .orElseThrow(() -> new ResourceNotFoundException("ModelVersion", versionId));
    }

    private static ModelVersionTag tagRow(ModelVersion version, String tag) {
        return ModelVersionTag.builder()
                .createdAt(Instant.now().truncatedTo(ChronoUnit.MICROS))
                .modelVersionId(version.getId())
                .tenantId(version.getTenantId())
                .artefactType(version.getArtefactType())
                .artefactKey(version.getArtefactKey())
                .tag(tag)
                .build();
    }

    private static void requireValid(RecordModelVersionCommand command) {
        if (command.artefactType() == null) {
            throw invalid("artefactType is required", "INVALID_ARTEFACT");
        }
        if (command.artefactKey() == null || !ARTEFACT_KEY.matcher(command.artefactKey()).matches()) {
            throw invalid("artefactKey must match [A-Za-z0-9._:-]{1,128}", "INVALID_ARTEFACT");
        }
        if (command.ownerVersionRef() == null || command.ownerVersionRef().isBlank()
                || command.ownerVersionRef().length() > 128) {
            throw invalid("ownerVersionRef is required (at most 128 characters)", "INVALID_ARTEFACT");
        }
        if (command.contentHash() == null || !CONTENT_HASH.matcher(command.contentHash()).matches()) {
            throw invalid("contentHash must be sha256:<64 lowercase hex characters>", "INVALID_CONTENT_HASH");
        }
        requireTag(command.versionTag());
    }

    private static void requireTag(String tag) {
        if (tag == null || !TAG.matcher(tag).matches()) {
            throw invalid("versionTag must match [A-Za-z0-9._-]{1,64}", "INVALID_VERSION_TAG");
        }
    }

    private static void requireEnvironment(String environment) {
        if (environment == null || !KNOWN_ENVIRONMENTS.contains(environment)) {
            throw invalid("Unknown environment; only '" + SEEDED_ENVIRONMENT + "' exists before DRG-315",
                    "UNKNOWN_ENVIRONMENT");
        }
    }

    private static void validateChangeSet(List<ChangeItem> changeSet) {
        for (ChangeItem item : changeSet) {
            if (item == null || item.itemId() == null || item.itemId().isBlank()
                    || item.itemId().length() > MAX_ITEM_ID || item.change() == null) {
                throw invalid("Every change-set item needs an itemId (at most 128 characters) and a change of "
                        + "ADDED, CHANGED or REMOVED", "INVALID_CHANGE_SET");
            }
        }
    }

    private static BusinessException invalid(String message, String code) {
        return new BusinessException(message, HttpStatus.UNPROCESSABLE_CONTENT, code);
    }

    private static BusinessException conflict(String message) {
        return new BusinessException(message, HttpStatus.CONFLICT, "VERSION_TAG_IN_USE");
    }

    private static String writeChangeSet(List<ChangeItem> changeSet) {
        try {
            return JSON.writeValueAsString(changeSet);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize change set", e);
        }
    }

    private static List<ChangeItem> readChangeSet(String json) {
        try {
            return new ArrayList<>(JSON.readValue(json, CHANGE_SET_TYPE));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored change set is not valid JSON", e);
        }
    }

    private static ModelVersionDto toDto(ModelVersion version, List<String> tagList) {
        return new ModelVersionDto(
                version.getUuid(),
                version.getArtefactType(),
                version.getArtefactKey(),
                version.getOwnerVersionRef(),
                version.getContentHash(),
                version.getVersionTag(),
                List.copyOf(tagList),
                readChangeSet(version.getChangeSet()),
                version.getChangeSummary(),
                version.getCreatedBy(),
                version.getCreatedAt());
    }

    private static String currentActorId() {
        return SecurityUtils.getCurrentUser()
                .map(UserContext::getUserId)
                .filter(value -> value != null && !value.isBlank())
                .orElse(null);
    }
}
