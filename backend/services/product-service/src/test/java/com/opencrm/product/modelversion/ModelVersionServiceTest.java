package com.opencrm.product.modelversion;

import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.ModelVersionCreatedEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * DRG-314 / BC-18-01: aggregate invariants of the ModelVersion (AC1 tag, change set, immutable content hash;
 * AC2 ModelVersionCreated; AC3 GetActiveVersion per environment). Persistence and the outbox are mocks.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("ModelVersion aggregate (DRG-314)")
class ModelVersionServiceTest {

    private static final String HASH_A = "sha256:" + "a".repeat(64);
    private static final String HASH_B = "sha256:" + "b".repeat(64);

    @Mock
    private ModelVersionRepository versions;
    @Mock
    private ModelVersionTagRepository tags;
    @Mock
    private ModelVersionActivationRepository activations;
    @Mock
    private OutboxEventPublisher outbox;

    private ModelVersionService service;

    @BeforeEach
    void setUp() {
        service = new ModelVersionService(versions, tags, activations, outbox);
    }

    private static RecordModelVersionCommand command(String hash, String tag, List<ChangeItem> changes) {
        return new RecordModelVersionCommand(ArtefactType.CATALOG, "catalog", "7", hash, tag, changes, "first cut");
    }

    private void stubSaves() {
        when(versions.save(any(ModelVersion.class))).thenAnswer(call -> {
            ModelVersion saved = call.getArgument(0);
            saved.setId(1L);
            saved.setUuid("mv-1");
            return saved;
        });
        when(tags.save(any(ModelVersionTag.class))).thenAnswer(call -> call.getArgument(0));
    }

    @Test
    @DisplayName("AC1+AC2: a new version stores tag, change set and hash, and emits ModelVersionCreated v1")
    void recordCreatesVersionTagAndEvent() {
        when(versions.findByContent(isNull(), eq(ArtefactType.CATALOG), eq("catalog"), eq(HASH_A)))
                .thenReturn(Optional.empty());
        when(tags.exists(isNull(), eq(ArtefactType.CATALOG), eq("catalog"), eq("v1"))).thenReturn(false);
        when(versions.existsForArtefact(isNull(), eq(ArtefactType.CATALOG), eq("catalog"))).thenReturn(false);
        stubSaves();

        ModelVersionDto dto = service.record(command(HASH_A, "v1", List.of()));

        assertThat(dto.versionId()).isEqualTo("mv-1");
        assertThat(dto.contentHash()).isEqualTo(HASH_A);
        assertThat(dto.versionTag()).isEqualTo("v1");
        assertThat(dto.tags()).containsExactly("v1");
        ArgumentCaptor<ModelVersionTag> tag = ArgumentCaptor.forClass(ModelVersionTag.class);
        verify(tags).save(tag.capture());
        assertThat(tag.getValue().getTag()).isEqualTo("v1");
        assertThat(tag.getValue().getModelVersionId()).isEqualTo(1L);

        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(outbox).publish(eq("ModelVersion"), eq("mv-1"),
                eq(EventContractRegistry.MODEL_VERSION_CREATED_V1), payload.capture());
        ModelVersionCreatedEvent event = (ModelVersionCreatedEvent) payload.getValue();
        assertThat(event.getVersionId()).isEqualTo("mv-1");
        assertThat(event.getArtefactType()).isEqualTo("CATALOG");
        assertThat(event.getContentHash()).isEqualTo(HASH_A);
        assertThat(event.getVersionTag()).isEqualTo("v1");
        assertThat(event.getChangeCount()).isZero();
    }

    @Test
    @DisplayName("P3: the same (artefact, content hash) again is a no-op duplicate: no row, no event")
    void duplicateContentHashIsNoOp() {
        ModelVersion existing = ModelVersion.builder().artefactType(ArtefactType.CATALOG).artefactKey("catalog")
                .ownerVersionRef("7").contentHash(HASH_A).versionTag("v1").changeSet("[]").build();
        existing.setId(1L);
        existing.setUuid("mv-1");
        when(versions.findByContent(isNull(), eq(ArtefactType.CATALOG), eq("catalog"), eq(HASH_A)))
                .thenReturn(Optional.of(existing));
        when(tags.findTagsOf(1L)).thenReturn(List.of("v1"));

        ModelVersionDto dto = service.record(command(HASH_A, "v2", List.of()));

        assertThat(dto.versionId()).isEqualTo("mv-1");
        assertThat(dto.versionTag()).isEqualTo("v1");
        verify(versions, never()).save(any());
        verify(tags, never()).save(any());
        verify(outbox, never()).publish(any(), any(), any(), any());
    }

    @Test
    @DisplayName("P4: a tag already used for the artefact is a 409, nothing is written or emitted")
    void duplicateTagIsConflict() {
        when(versions.findByContent(any(), any(), any(), any())).thenReturn(Optional.empty());
        when(tags.exists(isNull(), eq(ArtefactType.CATALOG), eq("catalog"), eq("v1"))).thenReturn(true);

        assertThatThrownBy(() -> service.record(command(HASH_B, "v1", List.of())))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT));
        verify(versions, never()).save(any());
        verify(outbox, never()).publish(any(), any(), any(), any());
    }

    @Test
    @DisplayName("P3: a content hash that is not sha256:<64 lowercase hex> is rejected")
    void malformedHashIsRejected() {
        for (String bad : new String[]{null, "", "abc", "sha256:ABC", "md5:" + "a".repeat(32),
                "sha256:" + "A".repeat(64), "sha256:" + "a".repeat(63)}) {
            assertThatThrownBy(() -> service.record(command(bad, "v1", List.of())))
                    .isInstanceOfSatisfying(BusinessException.class,
                            e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));
        }
        verify(versions, never()).save(any());
    }

    @Test
    @DisplayName("P4: tag pattern is [A-Za-z0-9._-]{1,64}")
    void malformedTagIsRejected() {
        for (String bad : new String[]{null, "", " ", "has space", "a/b", "x".repeat(65)}) {
            assertThatThrownBy(() -> service.record(command(HASH_A, bad, List.of())))
                    .isInstanceOfSatisfying(BusinessException.class,
                            e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));
        }
    }

    @Test
    @DisplayName("P5: an empty change set is only allowed for the first version of an artefact")
    void emptyChangeSetOnlyForFirstVersion() {
        when(versions.findByContent(any(), any(), any(), any())).thenReturn(Optional.empty());
        when(tags.exists(any(), any(), any(), any())).thenReturn(false);
        when(versions.existsForArtefact(isNull(), eq(ArtefactType.CATALOG), eq("catalog"))).thenReturn(true);

        assertThatThrownBy(() -> service.record(command(HASH_B, "v2", List.of())))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(e.getErrorCode()).isEqualTo("EMPTY_CHANGE_SET");
                });
        verify(versions, never()).save(any());
    }

    @Test
    @DisplayName("P5: a later version with a structured change set is stored as given")
    void laterVersionStoresChangeSet() {
        when(versions.findByContent(any(), any(), any(), any())).thenReturn(Optional.empty());
        when(tags.exists(any(), any(), any(), any())).thenReturn(false);
        when(versions.existsForArtefact(any(), any(), any())).thenReturn(true);
        stubSaves();

        ModelVersionDto dto = service.record(command(HASH_B, "v2",
                List.of(new ChangeItem("SKU-1", ChangeKind.CHANGED), new ChangeItem("SKU-2", ChangeKind.ADDED))));

        assertThat(dto.changeSet()).containsExactly(
                new ChangeItem("SKU-1", ChangeKind.CHANGED), new ChangeItem("SKU-2", ChangeKind.ADDED));
        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(outbox).publish(any(), any(), eq(EventContractRegistry.MODEL_VERSION_CREATED_V1), payload.capture());
        assertThat(((ModelVersionCreatedEvent) payload.getValue()).getChangeCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("P5: a change-set item needs a non-blank itemId and a change kind")
    void invalidChangeItemIsRejected() {
        assertThatThrownBy(() -> service.record(command(HASH_B, "v2",
                List.of(new ChangeItem(" ", ChangeKind.ADDED)))))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.record(command(HASH_B, "v2",
                List.of(new ChangeItem("SKU-1", null)))))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("P4: TagVersion adds a further label to an existing version; labels are never moved")
    void tagVersionAddsLabel() {
        ModelVersion existing = existingVersion();
        when(versions.findOwned("mv-1", null)).thenReturn(Optional.of(existing));
        when(tags.exists(isNull(), eq(ArtefactType.CATALOG), eq("catalog"), eq("stable"))).thenReturn(false);
        when(tags.save(any(ModelVersionTag.class))).thenAnswer(call -> call.getArgument(0));
        when(tags.findTagsOf(1L)).thenReturn(List.of("v1", "stable"));

        ModelVersionDto dto = service.tag("mv-1", "stable");

        assertThat(dto.tags()).containsExactly("v1", "stable");
        verify(tags).save(any(ModelVersionTag.class));
        verify(outbox, never()).publish(any(), any(), any(), any());
    }

    @Test
    @DisplayName("P4: tagging with a label already used by another version of the artefact is a 409")
    void tagAlreadyUsedIsConflict() {
        when(versions.findOwned("mv-1", null)).thenReturn(Optional.of(existingVersion()));
        when(tags.exists(isNull(), eq(ArtefactType.CATALOG), eq("catalog"), eq("stable"))).thenReturn(true);

        assertThatThrownBy(() -> service.tag("mv-1", "stable"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT));
        verify(tags, never()).save(any());
    }

    // ---- DRG-314 review finding (b3): the system tag pattern ^v\d+$ is reserved for the recorder ----------------

    @ParameterizedTest(name = "manual tag {0} is reserved (400 RESERVED_TAG)")
    @ValueSource(strings = {"v7", "v07", "v0", "v123456"})
    @DisplayName("b3: a manual tag matching ^v\\d+$ is refused with 400 RESERVED_TAG and nothing is written")
    void reservedSystemTagIsRefused(String tag) {
        when(versions.findOwned("mv-1", null)).thenReturn(Optional.of(existingVersion()));

        assertThatThrownBy(() -> service.tag("mv-1", tag))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getErrorCode()).isEqualTo("RESERVED_TAG");
                });
        verify(tags, never()).save(any());
    }

    @ParameterizedTest(name = "manual tag {0} is not reserved")
    @ValueSource(strings = {"v7a", "V7", "v", "v7.1", "v_7", "x7", "release-v7", "v-7", "7"})
    @DisplayName("b3: the reserved boundary is exactly ^v\\d+$; close variants stay usable")
    void nearMissesOfTheSystemPatternAreAllowed(String tag) {
        when(versions.findOwned("mv-1", null)).thenReturn(Optional.of(existingVersion()));
        when(tags.exists(isNull(), eq(ArtefactType.CATALOG), eq("catalog"), eq(tag))).thenReturn(false);
        when(tags.save(any(ModelVersionTag.class))).thenAnswer(call -> call.getArgument(0));
        when(tags.findTagsOf(1L)).thenReturn(List.of("v1", tag));

        assertThat(service.tag("mv-1", tag).tags()).contains(tag);
        verify(tags).save(any(ModelVersionTag.class));
    }

    @Test
    @DisplayName("b3: a reserved tag on a foreign or unknown version is still the 404, not a 400")
    void reservedTagOnForeignVersionIs404() {
        when(versions.findOwned("mv-x", null)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.tag("mv-x", "v7")).isInstanceOf(ResourceNotFoundException.class);
        verify(tags, never()).save(any());
    }

    @Test
    @DisplayName("b3: the recorder may still write a system tag vN; an unrelated manual tag does not block it")
    void recorderWritesSystemTagDespiteUnrelatedManualTags() {
        stubSaves();
        when(versions.findByContent(isNull(), eq(ArtefactType.CATALOG), eq("catalog"), eq(HASH_B)))
                .thenReturn(Optional.empty());
        // an admin already added "stable" / "v7a" to an earlier version; only the exact tag v7 is looked up
        when(tags.exists(isNull(), eq(ArtefactType.CATALOG), eq("catalog"), eq("v7"))).thenReturn(false);
        when(versions.existsForArtefact(isNull(), eq(ArtefactType.CATALOG), eq("catalog"))).thenReturn(true);

        ModelVersionDto dto = service.record(null, command(HASH_B, "v7",
                List.of(new ChangeItem("SKU-1", ChangeKind.CHANGED))));

        assertThat(dto.tags()).containsExactly("v7");
    }

    @Test
    @DisplayName("tag/activate/get of an unknown or foreign version id are the same 404")
    void unknownOrForeignVersionIs404() {
        when(versions.findOwned("other-tenant", null)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.tag("other-tenant", "stable")).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.activate("other-tenant", "production"))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.get("other-tenant")).isInstanceOf(ResourceNotFoundException.class);
        verify(tags, never()).save(any());
        verify(activations, never()).save(any());
    }

    @Test
    @DisplayName("P6: ActivateVersion makes a version live in `production`; GetActiveVersion returns the latest one")
    void activateThenGetActive() {
        ModelVersion existing = existingVersion();
        when(versions.findOwned("mv-1", null)).thenReturn(Optional.of(existing));
        when(activations.save(any(ModelVersionActivation.class))).thenAnswer(call -> call.getArgument(0));
        when(tags.findTagsOf(1L)).thenReturn(List.of("v1"));

        ActiveVersionDto activated = service.activate("mv-1", "production");

        assertThat(activated.environment()).isEqualTo("production");
        assertThat(activated.version().versionId()).isEqualTo("mv-1");

        ModelVersionActivation row = ModelVersionActivation.builder().modelVersionId(1L).environment("production")
                .artefactType(ArtefactType.CATALOG).artefactKey("catalog").build();
        when(activations.findLatest(isNull(), eq(ArtefactType.CATALOG), eq("catalog"), eq("production")))
                .thenReturn(Optional.of(row));
        when(versions.findById(1L)).thenReturn(Optional.of(existing));

        ActiveVersionDto active = service.getActive(ArtefactType.CATALOG, "catalog", "production");
        assertThat(active.version().contentHash()).isEqualTo(HASH_A);
    }

    @Test
    @DisplayName("P6: only the seeded `production` environment exists before DRG-315; others are 422")
    void unknownEnvironmentIsRejected() {
        for (String env : new String[]{"sandbox", "Production", "", "a b"}) {
            assertThatThrownBy(() -> service.activate("mv-1", env)).isInstanceOfSatisfying(BusinessException.class,
                    e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));
        }
        verify(activations, never()).save(any());
    }

    @Test
    @DisplayName("AC3: GetActiveVersion is 404 when nothing was activated for the environment")
    void getActiveWithoutActivationIs404() {
        when(activations.findLatest(any(), any(), any(), any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getActive(ArtefactType.CATALOG, "catalog", "production"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    private static ModelVersion existingVersion() {
        ModelVersion existing = ModelVersion.builder().artefactType(ArtefactType.CATALOG).artefactKey("catalog")
                .ownerVersionRef("7").contentHash(HASH_A).versionTag("v1").changeSet("[]").build();
        existing.setId(1L);
        existing.setUuid("mv-1");
        return existing;
    }
}
