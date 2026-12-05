package com.opencrm.crm.retention;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.security.CurrentActor;
import org.springframework.http.HttpStatus;

/** Who changed a policy or a hold. Refuses an unidentified actor rather than recording a blank one. */
final class RetentionActors {

    private RetentionActors() {
    }

    static String require(CurrentActor currentActor) {
        String id = currentActor.id();
        if (id == null || id.isBlank()) {
            throw new BusinessException("Current actor is missing", HttpStatus.UNAUTHORIZED, "ACTOR_REQUIRED");
        }
        return id;
    }
}
