package com.opencrm.contract.commitment;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class CommitmentAdapterBoundaryTest {
    @Test
    void jdbcAdapterDoesNotDependOnServiceOrController() throws IOException {
        var source = Path.of("src/main/java/com/opencrm/contract/commitment/JdbcCommitmentLedger.java");
        assertThat(Files.readString(source)).doesNotContain("MinimumSpendService", "CommitmentController");
    }
}
