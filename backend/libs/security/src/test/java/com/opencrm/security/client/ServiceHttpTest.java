package com.opencrm.security.client;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.HttpURLConnection;
import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;

class ServiceHttpTest {
    @Test
    void appliesAdr017TimeoutsBeforeConnecting() throws Exception {
        var connection = (HttpURLConnection) URI.create("http://127.0.0.1/").toURL().openConnection();
        ReflectionTestUtils.invokeMethod(ServiceHttp.requestFactory(), "prepareConnection", connection, "POST");
        assertThat(connection.getConnectTimeout()).isEqualTo(5_000);
        assertThat(connection.getReadTimeout()).isEqualTo(30_000);
    }
}
