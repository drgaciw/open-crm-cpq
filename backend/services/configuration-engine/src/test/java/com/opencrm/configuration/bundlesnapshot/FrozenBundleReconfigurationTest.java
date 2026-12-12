package com.opencrm.configuration.bundlesnapshot;

import com.opencrm.configuration.bundlesnapshot.FrozenBundleConfigDtos.BundleQuantityDelta;
import com.opencrm.configuration.bundlesnapshot.FrozenBundleConfigDtos.BundleUpgradePreviewDto;
import com.opencrm.configuration.bundlesnapshot.FrozenBundleConfigDtos.FrozenBundleLine;
import com.opencrm.configuration.bundlesnapshot.FrozenBundleConfigDtos.FrozenBundleStructure;
import com.opencrm.configuration.bundlesnapshot.FrozenBundleConfigDtos.PinnedBundleConfiguration;
import com.opencrm.configuration.hash.ConfigurationHasher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("unit")
@DisplayName("DRG-420 (A3.1): Configuration-engine frozen v7 bundle reopen/convert & non-mutating v7->v8 +2C upgrade preview")
class FrozenBundleReconfigurationTest {

    private final FrozenBundleReconfigurationService service = new FrozenBundleReconfigurationService();

    @Test
    @DisplayName("A3.1: Reopening & converting v7 configuration preserves selections, configurationHash & 6 C; v7->v8 upgrade preview surfaces +2 C without mutating v7")
    void a3_1_reopenConvertV7PreservesHashAnd6CAndUpgradePreviewShowsPlus2WithoutMutatingV7() {
        FrozenBundleStructure v7 = new FrozenBundleStructure(
                "v7", 100L, "BUNDLE-A", "sha256:v7-digest",
                List.of(
                        new FrozenBundleLine("BUNDLE-B", "v7-b", 2, true, 1, 10),
                        new FrozenBundleLine("COMP-C", "v7-c", 6, true, 1, 100)));
        FrozenBundleStructure v8 = new FrozenBundleStructure(
                "v8", 100L, "BUNDLE-A", "sha256:v8-digest",
                List.of(
                        new FrozenBundleLine("BUNDLE-B", "v8-b", 2, true, 1, 10),
                        new FrozenBundleLine("COMP-C", "v8-c", 8, true, 1, 100)));

        Map<String, String> selections = Map.of("region", "NA", "tier", "ENTERPRISE");
        String expectedV7Hash = ConfigurationHasher.compute(selections, "v7", "rules-2026.4");

        // 1. Pin v7 configuration
        PinnedBundleConfiguration pinnedV7 = service.pinConfiguration("sess-1", v7, "rules-2026.4", selections);
        assertThat(pinnedV7.configurationHash()).isEqualTo(expectedV7Hash);
        assertThat(pinnedV7.effectiveQuantities().get("COMP-C")).isEqualTo(6);

        // 2. Reopen & convert v7 after v8 is active -> preserves selections, hash, and 6 C
        PinnedBundleConfiguration reopenedV7 = service.reopenAndConvert(pinnedV7, v7);
        assertThat(reopenedV7.selections()).containsExactlyInAnyOrderEntriesOf(selections);
        assertThat(reopenedV7.configurationHash()).isEqualTo(expectedV7Hash);
        assertThat(reopenedV7.effectiveQuantities().get("COMP-C")).isEqualTo(6);

        // 3. Explicit upgrade/reconfigure preview v7 -> v8 surfaces exact +2 unit delta on COMP-C without mutating v7
        BundleUpgradePreviewDto preview = service.previewUpgrade(pinnedV7, v8);
        assertThat(preview.sourceCatalogVersion()).isEqualTo("v7");
        assertThat(preview.targetCatalogVersion()).isEqualTo("v8");
        assertThat(preview.sourceConfigurationHash()).isEqualTo(expectedV7Hash);
        assertThat(preview.targetConfigurationHash()).isNotEqualTo(expectedV7Hash);
        assertThat(preview.sourceMutated()).isFalse();
        assertThat(preview.quantityDeltas()).containsExactly(
                new BundleQuantityDelta("COMP-C", 6, 8, 2));

        // Original v7 configuration stays untouched at 6 C & original hash
        assertThat(pinnedV7.effectiveQuantities().get("COMP-C")).isEqualTo(6);
        assertThat(pinnedV7.configurationHash()).isEqualTo(expectedV7Hash);
    }
}
