package com.opencrm.pricing.optimization;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.pricing.procedure.PriceElement;
import com.opencrm.pricing.procedure.ProcedureStageType;
import com.opencrm.pricing.procedure.WaterfallExecution;
import com.opencrm.pricing.waterfall.WaterfallStepType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("unit")
@DisplayName("DRG-440 advice never becomes a price")
class AdvisoryBoundaryTest {

    @Test
    void anExecutedProcedureCannotContainAnAdvisoryElement() {
        assertThatThrownBy(() -> new WaterfallExecution("p", 1, BigDecimal.TEN, BigDecimal.TEN, null,
                List.of(element(true))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("advisory");
    }

    @Test
    void appliedElementsSerializeAsBeforeAndAdvisoryOnesSaySo() throws Exception {
        ObjectMapper mapper = new ObjectMapper();

        assertThat(mapper.writeValueAsString(element(false))).doesNotContain("advisory");
        assertThat(mapper.writeValueAsString(element(true))).contains("\"advisory\":true");
    }

    @Test
    void noOtherProductionCodeReadsTheOptimizer() throws IOException {
        Path root = Path.of("src/main/java/com/opencrm/pricing");
        try (Stream<Path> files = Files.walk(root)) {
            assertThat(files.filter(file -> file.toString().endsWith(".java"))
                    .filter(file -> !file.startsWith(root.resolve("optimization")))
                    .filter(AdvisoryBoundaryTest::usesOptimizer)
                    .toList()).isEmpty();
        }
    }

    private static boolean usesOptimizer(Path file) {
        try {
            return Files.readString(file).contains("com.opencrm.pricing.optimization");
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static PriceElement element(boolean advisory) {
        return new PriceElement(ProcedureStageType.MARGIN_GUIDANCE, WaterfallStepType.NET_PRICE, "d", BigDecimal.ONE,
                BigDecimal.TEN, "r", "n", advisory);
    }
}
