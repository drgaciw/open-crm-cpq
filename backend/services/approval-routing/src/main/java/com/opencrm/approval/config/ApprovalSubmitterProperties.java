package com.opencrm.approval.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code opencrm.approvals.submitters.*} (DRG-980): which service identities may submit approvals. Holding
 * {@code Internal.Invoke} is not enough, other services hold it too.
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "opencrm.approvals.submitters")
public class ApprovalSubmitterProperties {

    /**
     * Application (client) ids allowed to call the approval submit routes, matched against the {@code azp} claim
     * (else {@code appid}) of the verified token. Empty by default, which means nobody: both routes answer 403 until
     * an owner names quote-service's client id. Env: {@code OPENCRM_APPROVALS_SUBMITTERS_CLIENT_IDS} (comma separated).
     */
    private List<String> clientIds = new ArrayList<>();
}
