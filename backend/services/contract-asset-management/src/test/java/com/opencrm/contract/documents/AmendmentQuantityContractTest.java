package com.opencrm.contract.documents;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.DatabindException;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The DRG-537 draft client sends quantity text so JavaScript cannot round a commercial value. */
class AmendmentQuantityContractTest {
    private final JsonMapper mapper = JsonMapper.builder().build();

    @Test
    void readsDraftLineQuantitiesWithoutRoundingOrEnablingTheGatewayRoute() {
        var request = mapper.readValue("""
                {"lifecycleChangeRevision":1,"lines":[{
                  "startQty":"9007199254740993.000001","deltaQty":"-0.000001","endQty":"9007199254740993.000000",
                  "applicationUnitNo":1,"observedCommercialRevision":0
                }]}
                """, CreateAmendment.class);

        assertThat(request.lines()).hasSize(1);
        var line = request.lines().getFirst();
        assertThat(line.startQty()).isEqualByComparingTo("9007199254740993.000001");
        assertThat(line.deltaQty()).isEqualByComparingTo("-0.000001");
        assertThat(line.endQty()).isEqualByComparingTo(line.startQty().add(line.deltaQty()));
    }

    @Test
    void rejectsMalformedQuantityText() {
        assertThatThrownBy(() -> mapper.readValue("""
                {"startQty":"12m","applicationUnitNo":1,"observedCommercialRevision":0}
                """, LineCommand.class))
                .isInstanceOf(DatabindException.class).hasMessageContaining("startQty");
    }
}
