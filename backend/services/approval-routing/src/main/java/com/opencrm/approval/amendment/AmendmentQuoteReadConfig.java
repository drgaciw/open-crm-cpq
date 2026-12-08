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
 * Direct quote-service read for amendment OQ17 facts. The caller's token is relayed
 * ({@link OutboundAuth#relayUserToken()}); approval-routing does not call the gateway.
 */
@Configuration
public class AmendmentQuoteReadConfig {

    @Bean
    public AmendmentQuoteFactsSource amendmentQuoteFactsSource(
            @Value("${services.quote.url:http://localhost:8084}") String quoteServiceUrl,
            OutboundAuth outboundAuth,
            CommercialPolicyRepository policies,
            ObjectMapper objectMapper) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(30));
        RestClient quotes = RestClient.builder()
                .baseUrl(quoteServiceUrl)
                .requestFactory(factory)
                .requestInterceptor(outboundAuth.relayUserToken())
                .build();
        return new HttpAmendmentQuoteFactsSource(quotes, policies, objectMapper);
    }
}
