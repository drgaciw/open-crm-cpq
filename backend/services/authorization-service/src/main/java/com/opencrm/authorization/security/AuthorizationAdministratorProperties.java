package com.opencrm.authorization.security;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code opencrm.authorization.administrators.*} (DRG-965): which service identities may change roles and
 * permissions. Holding {@code Internal.Invoke} is not enough: quote-service and pricing-service hold it too.
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "opencrm.authorization.administrators")
public class AuthorizationAdministratorProperties {

    /**
     * Application (client) ids of the identities allowed to assign and revoke roles and to grant permissions, matched
     * against the {@code azp} claim (else {@code appid}) of the verified token. Empty by default, which means nobody:
     * the write routes answer 403 until an owner names an administrator. Env: {@code OPENCRM_AUTHORIZATION_ADMINISTRATORS_CLIENT_IDS}
     * (comma separated).
     */
    private List<String> clientIds = new ArrayList<>();
}
