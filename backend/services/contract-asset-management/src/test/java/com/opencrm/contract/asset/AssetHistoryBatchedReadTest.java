package com.opencrm.contract.asset;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.jpa.domain.Specification;

import java.time.LocalDate;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** DRG-938 PR B: id finders bind at most 1,000 ids per query and keep today's order. */
class AssetHistoryBatchedReadTest {
    private static final String ACCOUNT = "cust-938";

    @BeforeEach void signIn() { AssetReadTestCaller.signIn(); }
    @AfterEach void clear() { AssetReadTestCaller.clear(); }

    @Test
    @SuppressWarnings("unchecked")
    void accountFinderQueriesInBatchesOfAtMostOneThousandAndKeepsOrder() {
        AssetHistoryRepository repository = mock(AssetHistoryRepository.class);
        Set<String> ids = ids(2_500);
        AssetHistoryEntry late = row("late", "id-0", "2026-09-01", 1);
        AssetHistoryEntry early = row("early", "id-2400", "2026-01-01", 2);
        AssetHistoryEntry sameDayFirst = row("same-1", "id-1500", "2026-05-01", 3);
        AssetHistoryEntry sameDaySecond = row("same-2", "id-10", "2026-05-01", 4);
        when(repository.findByAccountIdAndAssetIdIn(eq(ACCOUNT), anyCollection())).thenAnswer(call -> {
            Collection<String> batch = call.getArgument(1);
            return List.of(late, early, sameDayFirst, sameDaySecond).stream()
                    .filter(row -> batch.contains(row.getAssetId())).toList();
        });

        List<AssetHistoryEntry> rows = new JpaAssetHistoryStore(repository).findByAccountIdAndAssetIdIn(ACCOUNT, ids);

        ArgumentCaptor<Collection<String>> batches = ArgumentCaptor.forClass(Collection.class);
        verify(repository, times(3)).findByAccountIdAndAssetIdIn(eq(ACCOUNT), batches.capture());
        assertThat(batches.getAllValues()).allSatisfy(batch -> assertThat(batch).hasSizeLessThanOrEqualTo(1_000));
        assertThat(batches.getAllValues().stream().mapToInt(collection -> collection.size()).sum()).isEqualTo(2_500);
        assertThat(rows).extracting(entry -> entry.getEventId())
                .containsExactly("early", "same-1", "same-2", "late");
    }

    @Test
    @SuppressWarnings("unchecked")
    void eventTypeFinderQueriesInBatchesOfAtMostOneThousandAndKeepsOrder() {
        AssetHistoryRepository repository = mock(AssetHistoryRepository.class);
        Set<String> ids = ids(1_001);
        AssetHistoryEntry second = row("second", "id-0", "2026-06-01", 2);
        AssetHistoryEntry first = row("first", "id-1000", "2026-06-01", 1);
        when(repository.findByEventTypeAndAssetIdIn(eq(AssetHistoryKind.SUPERSEDED), anyCollection()))
                .thenAnswer(call -> {
                    Collection<String> batch = call.getArgument(1);
                    return List.of(second, first).stream().filter(row -> batch.contains(row.getAssetId())).toList();
                });

        List<AssetHistoryEntry> rows = new JpaAssetHistoryStore(repository)
                .findByEventTypeAndAssetIdIn(AssetHistoryKind.SUPERSEDED, ids);

        ArgumentCaptor<Collection<String>> batches = ArgumentCaptor.forClass(Collection.class);
        verify(repository, times(2)).findByEventTypeAndAssetIdIn(eq(AssetHistoryKind.SUPERSEDED), batches.capture());
        assertThat(batches.getAllValues()).allSatisfy(batch -> assertThat(batch).hasSizeLessThanOrEqualTo(1_000));
        assertThat(rows).extracting(entry -> entry.getEventId()).containsExactly("first", "second");
    }

    @Test
    @SuppressWarnings("unchecked")
    void supersedeChainLoadsVisibleIdsOnce() {
        String a = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaa1";
        String b = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbb2";
        String hidden = "dddddddd-dddd-4ddd-8ddd-ddddddddddd4";
        AssetRepository assets = mock(AssetRepository.class);
        when(assets.findAll(any(Specification.class))).thenReturn(List.of(asset(a), asset(b)));
        InMemoryAssetHistoryStore store = new InMemoryAssetHistoryStore();
        AssetHistoryProjection projection = new AssetHistoryProjection(store, assets);
        projection.apply(link("s1", a, b));
        projection.apply(link("s2", b, hidden));

        SupersedeChainDto chain = projection.chain(a, "both");

        verify(assets, times(1)).findAll(any(Specification.class));
        assertThat(chain.getSuccessors()).extracting(supersedeHop -> supersedeHop.getAssetId()).containsExactly(b);
        assertThat(chain.getPredecessors()).isEmpty();
    }

    private static Set<String> ids(int count) {
        Set<String> ids = new LinkedHashSet<>();
        for (int i = 0; i < count; i++) {
            ids.add("id-" + i);
        }
        return ids;
    }

    private static AssetHistoryEntry row(String eventId, String assetId, String effective, long order) {
        AssetHistoryEntry row = new AssetHistoryEntry();
        row.setEventId(eventId);
        row.setAssetId(assetId);
        row.setAccountId(ACCOUNT);
        row.setEventType(AssetHistoryKind.SUPERSEDED);
        row.setEffectiveDate(LocalDate.parse(effective));
        row.setAppliedOrder(order);
        return row;
    }

    private static AssetHistoryFact link(String eventId, String asset, String successor) {
        return new AssetHistoryFact(eventId, AssetHistoryKind.SUPERSEDED, asset, ACCOUNT,
                LocalDate.parse("2026-03-01"), null, "amd-1", "1", asset, successor,
                null, null, null, null);
    }

    private static Asset asset(String uuid) {
        return Asset.builder().id(1L).uuid(uuid).build();
    }
}
