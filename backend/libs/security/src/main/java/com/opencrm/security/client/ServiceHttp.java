package com.opencrm.security.client;

import java.time.Duration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;

/** ADR-017 defaults for internal HTTP clients. Each caller selects its own outbound identity. */
public final class ServiceHttp {
    private ServiceHttp() {}

    public static SimpleClientHttpRequestFactory requestFactory() {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(30));
        return factory;
    }
}
