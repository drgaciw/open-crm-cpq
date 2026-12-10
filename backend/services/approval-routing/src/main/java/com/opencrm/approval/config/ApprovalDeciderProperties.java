package com.opencrm.approval.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code opencrm.approvals.deciders.*} (DRG-1036): dedicated service allowlist for amendment approval
 * decision and quote-read routes, strictly separated from {@link ApprovalSubmitterProperties}.
 * Empty by default (fail-closed: HTTP 403 until an owner explicitly names {@code quote-service}'s client id).
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "opencrm.approvals.deciders")
public class ApprovalDeciderProperties {

    /**
     * Application (client) ids allowed to call the amendment approval decision/read routes, matched against
     * the {@code azp} claim (else {@code appid}) of the verified token. Empty by default, which denies every
     * caller. At most one id: the list is pinned to the quote-service BFF, and a second id refuses to start.
     * Env: {@code OPENCRM_APPROVALS_DECIDERS_CLIENT_IDS} (bound through {@code application.yml}).
     */
    private List<String> clientIds = new ArrayList<>();
}
