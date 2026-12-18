package com.opencrm.contract.commitment;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class MinimumSpendSyncTest {
    @Test
    void previewAndSettlementRulesAreByteIdenticalExceptForThePackage() throws IOException {
        var cam = Path.of("src/main/java/com/opencrm/contract/commitment/MinimumSpend.java");
        var pricing = Path.of("../pricing-service/src/main/java/com/opencrm/pricing/commitment/MinimumSpend.java");
        assertThat(afterPackage(cam)).containsExactly(afterPackage(pricing));
    }

    private static byte[] afterPackage(Path source) throws IOException {
        try (var input = Files.newInputStream(source)) {
            assertThat(input.readNBytes(8)).as("Package declaration in %s", source)
                    .containsExactly("package ".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            for (int b; (b = input.read()) != '\n'; ) {
                if (b == -1) throw new IOException("Missing package line in " + source);
            }
            return input.readAllBytes();
        }
    }
}
