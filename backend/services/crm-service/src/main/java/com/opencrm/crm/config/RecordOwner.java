package com.opencrm.crm.config;

import com.opencrm.security.Caller;
import com.opencrm.security.SecurityUtils;

/**
 * DRG-961 slice B: records the owner server-side on create. The owner is recorded only; nothing filters or refuses
 * by owner (owner ruling 2026-12-06, roles only). An owner the request names explicitly is kept; when it is blank
 * the owner is the calling person ({@code oid}, else {@code sub}). A service caller or no caller leaves it empty.
 */
public final class RecordOwner {

    private RecordOwner() {
    }

    public static String ownerOrCaller(String requestedOwnerId) {
        if (requestedOwnerId != null && !requestedOwnerId.isBlank()) {
            return requestedOwnerId;
        }
        return SecurityUtils.getCurrentCaller()
                .filter(Caller.User.class::isInstance)
                .map(item -> item.actorId())
                .orElse(requestedOwnerId);
    }
}
