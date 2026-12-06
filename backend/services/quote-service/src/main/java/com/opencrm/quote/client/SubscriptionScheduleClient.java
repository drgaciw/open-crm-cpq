package com.opencrm.quote.client;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.security.SecurityUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * Direct internal schedule read authenticated by the quote service identity.
 *
 * <p>The internal route is not tenant scoped. When a person is calling (preview, authoring, lifecycle), the subscription
 * is first read through CAM's tenant-scoped route with the caller's own token (DRG-989): another tenant's subscription
 * and a missing one both answer 404, and the internal read is not made. Calls with no person (a renewal event) keep the
 * internal read alone. The tenant is never sent as a parameter; CAM takes it from the token.
 */
@Component
public class SubscriptionScheduleClient {
    private final RestClient client;
    private final RestClient ownership;
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();

    @Autowired
    public SubscriptionScheduleClient(@Qualifier("subscriptionScheduleRestClient") RestClient client,
                                      @Qualifier("subscriptionOwnershipRestClient") RestClient ownership) {
        this.client = client;
        this.ownership = ownership;
    }

    /** Internal read only, for callers that have no tenant-scoped counterpart. */
    public SubscriptionScheduleClient(RestClient client) { this(client, null); }

    public SubscriptionScheduleView byNumber(String number) {
        if (ownership != null && SecurityUtils.getCurrentUser().isPresent()) requireVisibleToCaller(number);
        try {
            String raw = client.get().uri("/internal/v1/subscriptions/by-number/{number}/ramp-schedule", number)
                    .retrieve().body(String.class);
            ApiResponse<SubscriptionScheduleView> response = json.readValue(raw, new TypeReference<>() {});
            if (response == null || !response.isSuccess() || response.getData() == null) throw new IllegalArgumentException("Missing schedule data");
            return response.getData();
        } catch (Exception ex) {
            throw unavailable();
        }
    }

    private void requireVisibleToCaller(String number) {
        try {
            ownership.get().uri("/api/v1/subscriptions/by-number/{number}/ramp-schedule", number)
                    .retrieve().toBodilessEntity();
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().value() == HttpStatus.NOT_FOUND.value()) {
                throw new BusinessException("Subscription not found", HttpStatus.NOT_FOUND, "SUBSCRIPTION_NOT_FOUND");
            }
            throw unavailable();
        } catch (Exception ex) {
            throw unavailable();
        }
    }

    private static BusinessException unavailable() {
        return new BusinessException("Cannot read the target subscription schedule; retry or choose a valid target",
                HttpStatus.BAD_GATEWAY, "SUBSCRIPTION_SCHEDULE_UNAVAILABLE");
    }
}
