package com.opencrm.crm.retention;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.security.CurrentActor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Retention windows per tenant and record type (DRG-313 AC1). Configuration only: nothing in this service, or
 * anywhere in this change, deletes or purges a record.
 */
@Service
public class RetentionPolicyService {

    /** ADR-033 D-02: archived records are kept 90 days unless the tenant sets another window. */
    public static final int DEFAULT_RETENTION_DAYS = 90;
    static final int MIN_RETENTION_DAYS = 1;
    static final int MAX_RETENTION_DAYS = 3650;

    private final RetentionPolicyStore store;
    private final CurrentActor currentActor;

    public RetentionPolicyService(RetentionPolicyStore store, CurrentActor currentActor) {
        this.store = store;
        this.currentActor = currentActor;
    }

    /** Every record type with its effective window, in enum order. */
    @Transactional(readOnly = true)
    public List<RetentionPolicyResponse> list(String tenant) {
        Map<RetentionRecordType, RetentionPolicyStore.PolicyRow> configured = new EnumMap<>(RetentionRecordType.class);
        store.findAll(tenant).forEach(row -> configured.put(row.recordType(), row));
        return java.util.Arrays.stream(RetentionRecordType.values())
                .map(type -> {
                    RetentionPolicyStore.PolicyRow row = configured.get(type);
                    return row == null
                            ? new RetentionPolicyResponse(type, DEFAULT_RETENTION_DAYS,
                                    RetentionPolicyResponse.Source.DEFAULT, null, null)
                            : configured(row);
                })
                .toList();
    }

    /** Effective window in days for every record type in the tenant. */
    @Transactional(readOnly = true)
    public Map<RetentionRecordType, Integer> effectiveDays(String tenant) {
        Map<RetentionRecordType, Integer> days = new EnumMap<>(RetentionRecordType.class);
        for (RetentionPolicyResponse policy : list(tenant)) {
            days.put(policy.recordType(), policy.retentionDays());
        }
        return days;
    }

    @Transactional
    public RetentionPolicyResponse set(String tenant, String recordType, RetentionPolicyRequest request) {
        RetentionRecordType type = RetentionRecordType.parse(recordType);
        Integer days = request.retentionDays();
        if (days == null || days < MIN_RETENTION_DAYS || days > MAX_RETENTION_DAYS) {
            throw new BusinessException(
                    "retentionDays must be between " + MIN_RETENTION_DAYS + " and " + MAX_RETENTION_DAYS,
                    HttpStatus.BAD_REQUEST,
                    "RETENTION_DAYS_OUT_OF_RANGE");
        }
        return configured(store.upsert(tenant, type, days, RetentionActors.require(currentActor)));
    }

    private static RetentionPolicyResponse configured(RetentionPolicyStore.PolicyRow row) {
        return new RetentionPolicyResponse(row.recordType(), row.retentionDays(),
                RetentionPolicyResponse.Source.CONFIGURED, row.updatedAt(), row.updatedBy());
    }
}
