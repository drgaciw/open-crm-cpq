package com.opencrm.crm.retention;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.security.CurrentActor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@Tag("unit")
@ExtendWith(MockitoExtension.class)
class RetentionPolicyServiceTest {

    private static final String TENANT = "tenant-a";

    @Mock
    private RetentionPolicyStore store;
    @Mock
    private CurrentActor currentActor;

    @Test
    void everyRecordTypeHasAWindowAndUnconfiguredOnesUseTheAdr033Default() {
        Instant at = Instant.parse("2026-12-01T00:00:00Z");
        when(store.findAll(TENANT)).thenReturn(List.of(
                new RetentionPolicyStore.PolicyRow(RetentionRecordType.DEAL, 365, at, "user:alice")));

        List<RetentionPolicyResponse> list = new RetentionPolicyService(store, currentActor).list(TENANT);

        assertThat(list).extracting(retentionPolicyResponse -> retentionPolicyResponse.recordType())
                .containsExactlyElementsOf(Arrays.asList(RetentionRecordType.values()));
        assertThat(list).filteredOn(p -> p.recordType() == RetentionRecordType.DEAL).singleElement()
                .satisfies(p -> {
                    assertThat(p.retentionDays()).isEqualTo(365);
                    assertThat(p.source()).isEqualTo(RetentionPolicyResponse.Source.CONFIGURED);
                });
        assertThat(list).filteredOn(p -> p.recordType() == RetentionRecordType.CONTACT).singleElement()
                .satisfies(p -> {
                    assertThat(p.retentionDays()).isEqualTo(RetentionPolicyService.DEFAULT_RETENTION_DAYS);
                    assertThat(p.source()).isEqualTo(RetentionPolicyResponse.Source.DEFAULT);
                });
        assertThat(RetentionPolicyService.DEFAULT_RETENTION_DAYS).isEqualTo(90);
    }

    @Test
    void settingAWindowStoresItForThatTenantAndType() {
        when(currentActor.id()).thenReturn("user:alice");
        Instant at = Instant.parse("2026-12-05T00:00:00Z");
        when(store.upsert(TENANT, RetentionRecordType.LEAD, 180, "user:alice"))
                .thenReturn(new RetentionPolicyStore.PolicyRow(RetentionRecordType.LEAD, 180, at, "user:alice"));

        RetentionPolicyResponse response = new RetentionPolicyService(store, currentActor)
                .set(TENANT, "lead", new RetentionPolicyRequest(180));

        assertThat(response.retentionDays()).isEqualTo(180);
        assertThat(response.source()).isEqualTo(RetentionPolicyResponse.Source.CONFIGURED);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 3651})
    void windowsOutsideOneDayToTenYearsAreRejected(int days) {
        assertThatThrownBy(() -> new RetentionPolicyService(store, currentActor)
                .set(TENANT, "CONTACT", new RetentionPolicyRequest(days)))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo("RETENTION_DAYS_OUT_OF_RANGE");
        verifyNoInteractions(store);
    }

    @ParameterizedTest
    @ValueSource(strings = {"AUDIT_ENTRY", "audit_entries", "OUTBOX_EVENT", "LEGAL_HOLD", ""})
    void onlyCrmBusinessRecordsHaveARetentionWindow(String type) {
        assertThatThrownBy(() -> new RetentionPolicyService(store, currentActor)
                .set(TENANT, type, new RetentionPolicyRequest(30)))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo("RETENTION_RECORD_TYPE_UNSUPPORTED");
        verifyNoInteractions(store);
    }

    @Test
    void theRecordTypesAreTheSoftDeletableCrmAggregatesOnly() {
        assertThat(RetentionRecordType.values()).extracting(item -> item.name())
                .containsExactly("CONTACT", "ORGANIZATION", "DEAL", "LEAD")
                .noneMatch(name -> name.contains("AUDIT"));
    }
}
