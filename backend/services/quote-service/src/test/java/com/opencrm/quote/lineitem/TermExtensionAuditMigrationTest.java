package com.opencrm.quote.lineitem;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** DRG-716 D-716-3: V1_22 only relaxes subscription_id, and its rollback never fabricates values. */
@DisplayName("DRG-716 V1_22 commercial_decision_audit migration guard")
class TermExtensionAuditMigrationTest {

    private static final String FILE = "V1_22__commercial_decision_audit_nullable_subscription.sql";

    @Test
    @DisplayName("V1_22 is one additive ALTER that drops NOT NULL on subscription_id")
    void onlyDropsNotNullOnSubscriptionId() throws IOException {
        String sql = Files.readString(migrationDir().resolve(FILE));
        List<String> statements = Arrays.stream(sql.split("\n"))
                .map(text -> text.strip())
                .filter(line -> !line.isEmpty() && !line.startsWith("--"))
                .toList();
        assertThat(statements).containsExactly(
                "ALTER TABLE commercial_decision_audit ALTER COLUMN subscription_id DROP NOT NULL;");
    }

    @Test
    @DisplayName("the manual rollback refuses while any row has a NULL subscription_id")
    void rollbackRefusesInsteadOfFabricating() throws IOException {
        String sql = Files.readString(migrationDir().resolve(FILE));
        assertThat(sql).contains("Rollback is manual");
        assertThat(sql).contains("subscription_id IS NULL");
        assertThat(sql).contains("RAISE EXCEPTION");
        assertThat(sql).contains("ALTER COLUMN subscription_id SET NOT NULL");
        assertThat(sql).doesNotContainIgnoringCase("UPDATE commercial_decision_audit");
        assertThat(sql).doesNotContain("pricing_audit_log");
    }

    private static Path migrationDir() {
        Path module = Path.of("src/main/resources/db/migration");
        return Files.isDirectory(module) ? module
                : Path.of("backend/services/quote-service/src/main/resources/db/migration");
    }
}
