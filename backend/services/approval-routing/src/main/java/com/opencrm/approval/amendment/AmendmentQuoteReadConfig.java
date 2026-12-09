package com.opencrm.approval.amendment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.approval.repository.CommercialPolicyRepository;
import com.opencrm.security.client.OutboundAuth;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;

/**
 * Direct reads for amendment OQ17 facts. The caller's token is relayed
 * ({@link OutboundAuth#relayUserToken()}); approval-routing does not call the gateway.
 * The subscription baseline uses the existing ramp-schedule route.
 */
@Configuration
public class AmendmentQuoteReadConfig {

    @Bean
    public AmendmentQuoteFactsSource amendmentQuoteFactsSource(
            @Value("${services.quote.url:http://localhost:8084}") String quoteServiceUrl,
            @Value("${services.contract-asset-management.url:http://localhost:8087}") String contractAssetUrl,
            OutboundAuth outboundAuth,
            CommercialPolicyRepository policies,
            ObjectMapper objectMapper) {
        return new HttpAmendmentQuoteFactsSource(
                client(quoteServiceUrl, outboundAuth),
                client(contractAssetUrl, outboundAuth),
                policies,
                objectMapper);
    }

    private static RestClient client(String baseUrl, OutboundAuth outboundAuth) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(30));
        return RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .requestInterceptor(outboundAuth.relayUserToken())
                .build();
    }
}
