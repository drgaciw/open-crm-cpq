package com.opencrm.contract.asset;

import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.AssetCreatedEvent;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-700 EffectiveAssetActivation entitlement lookup parity & conditional default bean")
class EffectiveAssetActivationEntitlementTest {

    private static final UUID ACTIVATION_ID = UUID.fromString("11111111-1111-4111-8111-000000000001");
    private static final UUID LINE_ID = UUID.fromString("11111111-1111-4111-8111-000000000201");
    private static final UUID CONTRACT_ID = UUID.fromString("11111111-1111-4111-8111-000000000301");
    private static final UUID TENANT_ID = UUID.fromString("11111111-1111-4111-8111-000000000401");
    private static final UUID ACCOUNT_ID = UUID.fromString("11111111-1111-4111-8111-000000000501");
    private static final LocalDate START = LocalDate.of(2026, 10, 1);
    private static final LocalDate END = LocalDate.of(2027, 9, 30);

    @Test
    @DisplayName("when EntitlementLookup resolves a real UUID, EffectiveAssetActivation stamps Asset.entitlementId and AssetCreated.entitlementId")
    void resolvedEntitlementIsStampedOnAssetAndAssetCreatedEvent() throws Exception {
        String realEntitlementId = UUID.randomUUID().toString();
        EntitlementLookup lookup = new EntitlementLookup() {
            @Override
            public Optional<String> findEntitlementId(String contractLineId) {
                return Optional.empty();
            }

            @Override
            public Optional<String> findEntitlementId(UUID tenantId, String contractLineId) {
                assertThat(tenantId).isEqualTo(TENANT_ID);
                assertThat(contractLineId).isEqualTo(LINE_ID.toString());
                return Optional.of(realEntitlementId);
            }
        };

        TestFixture fx = fixtureWith(lookup);
        boolean applied = fx.activation.applyNext(START);

        assertThat(applied).isTrue();
        ArgumentCaptor<Asset> assetCaptor = ArgumentCaptor.forClass(Asset.class);
        verify(fx.assets).save(assetCaptor.capture());
        assertThat(assetCaptor.getValue().getEntitlementId()).isEqualTo(realEntitlementId);
        assertThat(assetCaptor.getValue().getContractLineId()).isEqualTo(LINE_ID.toString());

        ArgumentCaptor<AssetCreatedEvent> eventCaptor = ArgumentCaptor.forClass(AssetCreatedEvent.class);
        verify(fx.outbox).publish(eq(AssetEventPublisher.AGGREGATE_TYPE), anyString(), any(), eventCaptor.capture(), any());
        assertThat(eventCaptor.getValue().entitlementId()).isEqualTo(realEntitlementId);
        assertThat(eventCaptor.getValue().contractLineId()).isEqualTo(LINE_ID.toString());
    }

    @Test
    @DisplayName("when EmptyEntitlementLookup returns empty, entitlementId stays null cleanly with zero synthetic IDs")
    void emptyEntitlementLookupLeavesEntitlementIdNull() throws Exception {
        TestFixture fx = fixtureWith(new EmptyEntitlementLookup());
        boolean applied = fx.activation.applyNext(START);

        assertThat(applied).isTrue();
        ArgumentCaptor<Asset> assetCaptor = ArgumentCaptor.forClass(Asset.class);
        verify(fx.assets).save(assetCaptor.capture());
        assertThat(assetCaptor.getValue().getEntitlementId()).isNull();

        ArgumentCaptor<AssetCreatedEvent> eventCaptor = ArgumentCaptor.forClass(AssetCreatedEvent.class);
        verify(fx.outbox).publish(eq(AssetEventPublisher.AGGREGATE_TYPE), anyString(), any(), eventCaptor.capture(), any());
        assertThat(eventCaptor.getValue().entitlementId()).isNull();
    }

    @Test
    @DisplayName("dryRunEntitlementLinkCoverage is read-only and counts missing vs resolvable links without mutating DB")
    void dryRunEntitlementLinkCoverageIsReadOnly() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        EntityManager em = mock(EntityManager.class);
        AssetRepository assets = mock(AssetRepository.class);
        OutboxEventPublisher outbox = mock(OutboxEventPublisher.class);
        AssetAuditOutbox audit = mock(AssetAuditOutbox.class);
        AssetHistoryProjection history = mock(AssetHistoryProjection.class);

        when(jdbc.queryForList(contains("where entitlement_id is null"), eq(String.class)))
                .thenReturn(List.of(LINE_ID.toString(), "line-unresolved"));

        EntitlementLookup lookup = lineId -> LINE_ID.toString().equals(lineId)
                ? Optional.of(UUID.randomUUID().toString())
                : Optional.empty();
        EffectiveAssetActivation activation = new EffectiveAssetActivation(
                jdbc, em, assets, lookup, new AssetEventPublisher(outbox), audit, history, false);

        EffectiveAssetActivation.EntitlementBackfillDryRun dryRun = activation.dryRunEntitlementLinkCoverage();

        assertThat(dryRun.assetsMissingEntitlement()).isEqualTo(2);
        assertThat(dryRun.resolvableCount()).isEqualTo(1);
        assertThat(dryRun.resolvableContractLineIds()).containsExactly(LINE_ID.toString());
        verify(jdbc, never()).update(anyString(), Mockito.<Object[]>any());
        verify(assets, never()).save(any());
    }

    @Test
    @DisplayName("@ConditionalOnMissingBean(EntitlementLookup.class) falls back to EmptyEntitlementLookup and yields to custom bean")
    void emptyEntitlementLookupIsConditionalOnMissingBean() {
        ApplicationContextRunner runner = new ApplicationContextRunner();

        runner.withUserConfiguration(EntitlementLookupConfiguration.class)
                .run(context -> {
                    assertThat(context).hasSingleBean(EntitlementLookup.class);
                    assertThat(context.getBean(EntitlementLookup.class)).isInstanceOf(EmptyEntitlementLookup.class);
                    assertThat(context.getBean(EntitlementLookup.class).findEntitlementId("line-1")).isEmpty();
                });

        runner.withUserConfiguration(CustomEntitlementConfig.class, EntitlementLookupConfiguration.class)
                .run(context -> {
                    assertThat(context).hasSingleBean(EntitlementLookup.class);
                    assertThat(context).doesNotHaveBean(EmptyEntitlementLookup.class);
                    assertThat(context.getBean(EntitlementLookup.class).findEntitlementId("line-1"))
                            .contains("ent-custom-123");
                });

        runner.withUserConfiguration(EntitlementLookupConfiguration.class, CustomEntitlementComponent.class)
                .run(context -> {
                    assertThat(context).hasSingleBean(EntitlementLookup.class);
                    assertThat(context.getBean(EntitlementLookup.class)).isInstanceOf(CustomEntitlementComponent.class);
                    assertThat(context.getBean(EntitlementLookup.class).findEntitlementId("line-1"))
                            .contains("ent-component-456");
                });
    }

    @Configuration(proxyBeanMethods = false)
    static class CustomEntitlementConfig {
        @Bean
        EntitlementLookup customEntitlementLookup() {
            return lineId -> Optional.of("ent-custom-123");
        }
    }

    static class CustomEntitlementComponent implements EntitlementLookup {
        @Override
        public Optional<String> findEntitlementId(String contractLineId) {
            return Optional.of("ent-component-456");
        }
    }

    private record TestFixture(
            EffectiveAssetActivation activation,
            AssetRepository assets,
            OutboxEventPublisher outbox) {
    }

    @SuppressWarnings("unchecked")
    private static TestFixture fixtureWith(EntitlementLookup lookup) throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        EntityManager em = mock(EntityManager.class);
        AssetRepository assets = mock(AssetRepository.class);
        OutboxEventPublisher outbox = mock(OutboxEventPublisher.class);
        AssetAuditOutbox audit = mock(AssetAuditOutbox.class);
        AssetHistoryProjection history = mock(AssetHistoryProjection.class);

        ResultSet receiptRow = mock(ResultSet.class);
        when(receiptRow.getObject("activation_id", UUID.class)).thenReturn(ACTIVATION_ID);
        when(receiptRow.getObject("activated_on", LocalDate.class)).thenReturn(START);
        when(receiptRow.getLong("subscription_id")).thenReturn(77L);
        when(receiptRow.getObject("contract_line_id", UUID.class)).thenReturn(LINE_ID);
        when(receiptRow.getObject("contract_id", UUID.class)).thenReturn(CONTRACT_ID);
        when(receiptRow.getObject("tenant_id", UUID.class)).thenReturn(TENANT_ID);
        when(receiptRow.getObject("customer_account_id", UUID.class)).thenReturn(ACCOUNT_ID);
        when(receiptRow.getString("external_customer_id")).thenReturn("cust-1");
        when(receiptRow.getString("quote_id")).thenReturn("Q-1");
        when(receiptRow.getString("accepted_line_uuid")).thenReturn(LINE_ID.toString());
        when(receiptRow.getString("product_ref")).thenReturn("SKU-1");
        when(receiptRow.getBigDecimal("quantity")).thenReturn(BigDecimal.ONE);
        when(receiptRow.getObject("effective_start", LocalDate.class)).thenReturn(START);
        when(receiptRow.getObject("effective_end", LocalDate.class)).thenReturn(END);

        when(jdbc.query(contains("from asset_activation_receipts"), any(RowMapper.class), eq(START)))
                .thenAnswer(inv -> {
                    RowMapper<?> mapper = inv.getArgument(1);
                    return List.of(mapper.mapRow(receiptRow, 0));
                });
        when(jdbc.query(contains("from subscriptions s"), any(RowMapper.class), eq(START), eq(77L), eq(LINE_ID)))
                .thenAnswer(inv -> {
                    RowMapper<?> mapper = inv.getArgument(1);
                    return List.of(mapper.mapRow(receiptRow, 0));
                });
        when(jdbc.queryForObject(contains("from assets where"), eq(Boolean.class), eq(77L), eq(LINE_ID.toString())))
                .thenReturn(false);

        when(assets.save(any(Asset.class))).thenAnswer(inv -> {
            Asset asset = inv.getArgument(0);
            if (asset.getUuid() == null) {
                asset.setUuid(UUID.randomUUID().toString());
            }
            return asset;
        });

        EffectiveAssetActivation activation = new EffectiveAssetActivation(
                jdbc, em, assets, lookup, new AssetEventPublisher(outbox), audit, history, false);
        return new TestFixture(activation, assets, outbox);
    }
}
