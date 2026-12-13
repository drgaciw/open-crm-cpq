package com.opencrm.security.test;

import jakarta.persistence.Entity;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ApiBoundaryTest {
    @Entity
    static class StoredRecord {}

    @Test
    void rejectsPersistenceModelsInTheResolvedWireGraph() {
        assertThatThrownBy(() -> FrontendContracts.requireWireType(StoredRecord.class))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("StoredRecord");
    }
}
