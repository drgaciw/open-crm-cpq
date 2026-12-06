package com.opencrm.approval.service;

import com.opencrm.common.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** DRG-980 review F2: the acting user is a GUID, stored lower-case so the self-approval compare is exact. */
@Tag("unit")
@DisplayName("acting user: GUID shape, lower-case")
class ActingUserTest {

    @Test
    void upperCaseGuidIsNormalizedToLowerCase() {
        assertThat(ActingUser.require(" 0A1B2C3D-0000-4000-8000-0000000005E1 "))
                .isEqualTo("0a1b2c3d-0000-4000-8000-0000000005e1");
    }

    @Test
    void anythingButAGuidIsRefused() {
        for (String bad : new String[]{null, "", "  ", "seller", "service:quote-service", "1234", "not-a-guid-at-all",
                "0a1b2c3d-0000-4000-8000-0000000005e1x"}) {
            assertThatThrownBy(() -> ActingUser.require(bad))
                    .isInstanceOf(BusinessException.class)
                    .extracting("errorCode").isEqualTo("INVALID_ACTING_USER");
        }
    }
}
