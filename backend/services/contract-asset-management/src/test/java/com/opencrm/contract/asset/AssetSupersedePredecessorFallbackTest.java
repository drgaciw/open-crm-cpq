package com.opencrm.contract.asset;

import org.mockito.ArgumentMatchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.domain.Specification;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** DRG-938 PR A: the backward walk falls back to the link's own asset id, like the forward walk. */
class AssetSupersedePredecessorFallbackTest {
    private static final String A = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaa1";
    private static final String B = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbb2";
    private static final String HIDDEN = "dddddddd-dddd-4ddd-8ddd-ddddddddddd4";
    private static final String ACCOUNT = "cust-938";

    @BeforeEach void signIn() { AssetReadTestCaller.signIn(); }
    @AfterEach void clear() { AssetReadTestCaller.clear(); }

    @Test
    void backwardWalkUsesTheLinkAssetWhenPredecessorIsBlank() {
        AssetHistoryProjection projection = new AssetHistoryProjection(new InMemoryAssetHistoryStore());
        projection.apply(link("s1", A, B));

        SupersedeChainDto fromB = projection.chain(B, "predecessors");
        assertThat(fromB.getPredecessors()).extracting(supersedeHop -> supersedeHop.getAssetId()).containsExactly(A);

        SupersedeChainDto fromA = projection.chain(A, "successors");
        assertThat(fromA.getSuccessors()).extracting(supersedeHop -> supersedeHop.getAssetId()).containsExactly(B);
    }

    @Test
    void aHiddenFallbackAssetStaysHidden() {
        AssetRepository assets = mock(AssetRepository.class);
        when(assets.findAll(ArgumentMatchers.<Specification<Asset>>notNull())).thenReturn(List.of(asset(B)));
        AssetHistoryStore store = mock(AssetHistoryStore.class);
        AssetHistoryEntry row = new AssetHistoryEntry();
        row.setEventId("s-hidden");
        row.setAssetId(HIDDEN);
        row.setAccountId(ACCOUNT);
        row.setEventType(AssetHistoryKind.SUPERSEDED);
        row.setEffectiveDate(LocalDate.parse("2026-03-01"));
        row.setSuccessorAssetId(B);
        row.setAppliedOrder(1L);
        when(store.findByEventTypeAndAssetIdIn(eq(AssetHistoryKind.SUPERSEDED), anyCollection()))
                .thenReturn(List.of(row));
        AssetHistoryProjection projection = new AssetHistoryProjection(store, assets);

        assertThat(projection.chain(B, "predecessors").getPredecessors()).isEmpty();
    }

    private static AssetHistoryFact link(String eventId, String asset, String successor) {
        return new AssetHistoryFact(eventId, AssetHistoryKind.SUPERSEDED, asset, ACCOUNT,
                LocalDate.parse("2026-03-01"), null, "amd-1", "1", null, successor,
                null, null, null, null);
    }

    private static Asset asset(String uuid) {
        return Asset.builder().id(1L).uuid(uuid).build();
    }
}
