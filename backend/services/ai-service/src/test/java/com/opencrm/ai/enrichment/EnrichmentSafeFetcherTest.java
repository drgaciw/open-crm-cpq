package com.opencrm.ai.enrichment;

import com.opencrm.ai.enrichment.EnrichmentSafeFetcher.FetchResult;
import com.opencrm.ai.enrichment.EnrichmentSafeFetcher.RawHttpResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.fail;

@Tag("unit")
@DisplayName("DRG-513 AC-4: EnrichmentSafeFetcher SSRF guard & redirect hop re-validation")
class EnrichmentSafeFetcherTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-09T18:00:00Z"), ZoneOffset.UTC);

    @ParameterizedTest
    @ValueSource(strings = {
            "127.0.0.1", "127.8.2.1",
            "10.0.0.1", "10.255.255.254",
            "172.16.0.1", "172.31.255.255",
            "192.168.0.1", "192.168.1.42",
            "169.254.169.254", "169.254.1.1",
            "100.64.0.1", "100.127.255.255",
            "0.0.0.0", "224.0.0.1", "255.255.255.255",
            "::1", "::", "fe80::1", "fc00::1", "fdff::1",
            "ff02::1", "::ffff:127.0.0.1", "::ffff:10.0.0.1", "::ffff:169.254.169.254",
            "64:ff9b::a00:1", "2002:0a00:0001::1", "2001::1"
    })
    void rejectsPrivateLoopbackLinkLocalMetadataAndNonPublicIps(String ip) throws Exception {
        InetAddress address = InetAddress.getByName(ip);
        assertThatThrownBy(() -> EnrichmentSafeFetcher.requirePublic(address))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("non-public");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://acme.example",
            "file:///etc/passwd",
            "https://user:pass@acme.example",
            "https://acme.example:8443/about",
            "https://acme.example/#frag",
            "https://acme.example\r\nHost: evil.example"
    })
    void rejectsNonHttpsOrMalformedUrls(String url) {
        assertThatThrownBy(() -> EnrichmentSafeFetcher.validateUrl(url))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void permitsValidPublicHttpsFetchAndPinsResolvedIp() throws Exception {
        InetAddress publicIp = InetAddress.getByName("93.184.216.34");
        AtomicInteger dnsCalls = new AtomicInteger();
        EnrichmentSafeFetcher fetcher = new EnrichmentSafeFetcher(
                host -> {
                    dnsCalls.incrementAndGet();
                    return new InetAddress[]{publicIp};
                },
                (uri, addr) -> {
                    assertThat(addr).isSameAs(publicIp);
                    assertThat(uri.getHost()).isEqualTo("acme.example");
                    return new RawHttpResponse(200, null, "text/html",
                            "<html><head><script>bad()</script></head><body><h1>Acme Corp</h1><p>Cloud SaaS</p></body></html>"
                                    .getBytes(StandardCharsets.UTF_8));
                },
                3,
                FIXED_CLOCK);

        FetchResult result = fetcher.fetch("https://acme.example/about");
        assertThat(result.finalUrl()).isEqualTo("https://acme.example/about");
        assertThat(result.plainText()).isEqualTo("Acme Corp Cloud SaaS");
        assertThat(result.redirectsFollowed()).isEqualTo(0);
        assertThat(result.fetchedAt()).isEqualTo(FIXED_CLOCK.instant());
        assertThat(dnsCalls.get()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "https://127.0.0.1/admin",
            "https://10.0.0.1/internal",
            "https://169.254.169.254/latest/meta-data/",
            "https://internal-hop.example/secret"
    })
    void deniesRedirectFromPublicHostToLoopbackPrivateOrMetadataIp(String redirectTarget) throws Exception {
        InetAddress publicIp = InetAddress.getByName("93.184.216.34");
        InetAddress metadataIp = InetAddress.getByName("169.254.169.254");
        AtomicInteger transportCalls = new AtomicInteger();

        EnrichmentSafeFetcher fetcher = new EnrichmentSafeFetcher(
                host -> switch (host) {
                    case "public.example" -> new InetAddress[]{publicIp};
                    case "internal-hop.example" -> new InetAddress[]{metadataIp};
                    default -> new InetAddress[]{InetAddress.getByName(host)};
                },
                (uri, addr) -> {
                    int call = transportCalls.incrementAndGet();
                    if (call == 1) {
                        assertThat(uri.getHost()).isEqualTo("public.example");
                        return new RawHttpResponse(302, redirectTarget, null, new byte[0]);
                    }
                    fail("Must NEVER connect to non-public redirect target: " + uri + " (" + addr + ")");
                    return null;
                },
                3,
                FIXED_CLOCK);

        assertThatThrownBy(() -> fetcher.fetch("https://public.example/start"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("non-public");
        assertThat(transportCalls.get()).isEqualTo(1);
    }

    @Test
    void deniesRedirectDowngradingFromHttpsToHttp() throws Exception {
        InetAddress publicIp = InetAddress.getByName("93.184.216.34");
        EnrichmentSafeFetcher fetcher = new EnrichmentSafeFetcher(
                host -> new InetAddress[]{publicIp},
                (uri, addr) -> new RawHttpResponse(301, "http://acme.example/plain", null, new byte[0]),
                3,
                FIXED_CLOCK);

        assertThatThrownBy(() -> fetcher.fetch("https://acme.example/start"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("HTTPS");
    }

    @Test
    void followsSafePublicRedirectsAndRevalidatesEveryHop() throws Exception {
        Map<String, InetAddress> dns = Map.of(
                "start.example", InetAddress.getByName("93.184.216.34"),
                "www.acme.example", InetAddress.getByName("8.8.8.8"));
        AtomicInteger dnsLookups = new AtomicInteger();

        EnrichmentSafeFetcher fetcher = new EnrichmentSafeFetcher(
                host -> {
                    dnsLookups.incrementAndGet();
                    return new InetAddress[]{dns.get(host)};
                },
                (uri, addr) -> {
                    if ("start.example".equals(uri.getHost())) {
                        return new RawHttpResponse(301, "https://www.acme.example/company", null, new byte[0]);
                    }
                    if ("/company".equals(uri.getPath())) {
                        return new RawHttpResponse(307, "/about", null, new byte[0]);
                    }
                    return new RawHttpResponse(200, null, "text/plain",
                            "Acme builds industrial CPQ software".getBytes(StandardCharsets.UTF_8));
                },
                3,
                FIXED_CLOCK);

        FetchResult result = fetcher.fetch("https://start.example/");
        assertThat(result.finalUrl()).isEqualTo("https://www.acme.example/about");
        assertThat(result.plainText()).isEqualTo("Acme builds industrial CPQ software");
        assertThat(result.redirectsFollowed()).isEqualTo(2);
        assertThat(dnsLookups.get()).isEqualTo(3);
    }

    @Test
    void deniesWhenRedirectHopLimitIsExceeded() throws Exception {
        InetAddress publicIp = InetAddress.getByName("93.184.216.34");
        AtomicInteger hops = new AtomicInteger();
        EnrichmentSafeFetcher fetcher = new EnrichmentSafeFetcher(
                host -> new InetAddress[]{publicIp},
                (uri, addr) -> new RawHttpResponse(302, "https://loop.example/hop-" + hops.incrementAndGet(), null, new byte[0]),
                3,
                FIXED_CLOCK);

        assertThatThrownBy(() -> fetcher.fetch("https://loop.example/start"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("redirect hop limit exceeded");
        assertThat(hops.get()).isEqualTo(4); // initial hop 0 + hops 1, 2, 3 -> 4th redirect rejected
    }

    @Test
    void parsesRawRedirectAndOkHttpResponsesSafely() throws Exception {
        String redirectWire = "HTTP/1.1 302 Found\r\nLocation: https://www.acme.example/new\r\n\r\n";
        RawHttpResponse redirect = EnrichmentSafeFetcher.parseRawResponse(
                new ByteArrayInputStream(redirectWire.getBytes(StandardCharsets.US_ASCII)));
        assertThat(redirect.statusCode()).isEqualTo(302);
        assertThat(redirect.location()).isEqualTo("https://www.acme.example/new");

        String okWire = "HTTP/1.0 200 OK\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: 5\r\n\r\nhello";
        RawHttpResponse ok = EnrichmentSafeFetcher.parseRawResponse(
                new ByteArrayInputStream(okWire.getBytes(StandardCharsets.US_ASCII)));
        assertThat(ok.statusCode()).isEqualTo(200);
        assertThat(new String(ok.body(), StandardCharsets.UTF_8)).isEqualTo("hello");

        String binaryWire = "HTTP/1.0 200 OK\r\nContent-Type: application/pdf\r\n\r\n%PDF";
        assertThatThrownBy(() -> EnrichmentSafeFetcher.parseRawResponse(
                new ByteArrayInputStream(binaryWire.getBytes(StandardCharsets.US_ASCII))))
                .isInstanceOf(IOException.class);
    }
}
