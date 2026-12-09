package com.opencrm.ai.enrichment;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.swing.text.MutableAttributeSet;
import javax.swing.text.html.HTML;
import javax.swing.text.html.HTMLEditorKit;
import javax.swing.text.html.parser.ParserDelegator;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * SSRF-guarded outbound fetcher for DRG-513 enrichment (ADR-029 D-07).
 *
 * <p>Enforces public-HTTPS-only destinations, rejects private, loopback, link-local, metadata,
 * CGNAT, multicast, ULA, and mapped IPv6 ranges, pins every socket directly to the validated IP
 * (preventing DNS rebinding), strips cookies/credentials, caps response size/time, and handles
 * HTTP 301/302/303/307/308 redirects manually up to {@code maxRedirects} hops while re-validating
 * the target URL and re-checking EVERY resolved IP address on EVERY redirect hop.
 */
@Component
public class EnrichmentSafeFetcher {

    static final int MAX_BYTES = 262_144;
    static final int MAX_TEXT = 8_000;
    private static final int TIMEOUT_MS = 3_000;
    private static final int MAX_REDIRECT_CAP = 5;
    private static final Set<Integer> REDIRECT_STATUSES = Set.of(301, 302, 303, 307, 308);
    private static final Semaphore SLOTS = new Semaphore(4);

    @FunctionalInterface
    interface Resolver {
        InetAddress[] resolve(String host) throws IOException;
    }

    @FunctionalInterface
    interface Transport {
        RawHttpResponse get(URI uri, InetAddress address) throws IOException;
    }

    public record RawHttpResponse(int statusCode, String location, String contentType, byte[] body) {
    }

    public record FetchResult(String finalUrl, String plainText, int redirectsFollowed, Instant fetchedAt) {
    }

    private final Resolver resolver;
    private final Transport transport;
    private final int maxRedirects;
    private final Clock clock;

    @Autowired
    public EnrichmentSafeFetcher(EnrichmentProperties properties) {
        this(InetAddress::getAllByName, EnrichmentSafeFetcher::fetchPinned,
                clampRedirects(properties.getMaxRedirects()), Clock.systemUTC());
    }

    EnrichmentSafeFetcher(Resolver resolver, Transport transport, int maxRedirects, Clock clock) {
        this.resolver = resolver;
        this.transport = transport;
        this.maxRedirects = clampRedirects(maxRedirects);
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public FetchResult fetch(String initialUrl) {
        URI initialUri = validateUrl(initialUrl);
        if (!SLOTS.tryAcquire()) {
            throw new IllegalArgumentException("enrichment fetch busy");
        }
        var future = new CompletableFuture<FetchResult>();
        Thread.ofVirtual().start(() -> {
            try {
                future.complete(executeWithRedirects(initialUri));
            } catch (Exception ex) {
                future.completeExceptionally(ex);
            } finally {
                SLOTS.release();
            }
        });
        try {
            return future.get(10, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalArgumentException("enrichment fetch interrupted", ex);
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof IllegalArgumentException iae) {
                throw iae;
            }
            throw new IllegalArgumentException(
                    cause != null && cause.getMessage() != null ? cause.getMessage() : "website rejected or unavailable",
                    cause);
        } catch (TimeoutException ex) {
            throw new IllegalArgumentException("enrichment fetch timed out", ex);
        }
    }

    private FetchResult executeWithRedirects(URI initialUri) throws IOException {
        URI current = initialUri;
        for (int hop = 0; hop <= maxRedirects; hop++) {
            InetAddress[] addresses = resolver.resolve(current.getHost());
            if (addresses == null || addresses.length == 0) {
                throw new IllegalArgumentException("no DNS addresses for host");
            }
            for (InetAddress address : addresses) {
                requirePublic(address);
            }
            RawHttpResponse response = transport.get(current, addresses[0]);
            if (response.statusCode() == 200) {
                byte[] body = response.body() == null ? new byte[0] : response.body();
                if (body.length > MAX_BYTES) {
                    throw new IllegalArgumentException("website too large");
                }
                String text = plainText(new String(body, StandardCharsets.UTF_8));
                return new FetchResult(current.toString(), text, hop, clock.instant());
            }
            if (REDIRECT_STATUSES.contains(response.statusCode())) {
                if (hop >= maxRedirects) {
                    throw new IllegalArgumentException("redirect hop limit exceeded (" + maxRedirects + ")");
                }
                current = resolveRedirect(current, response.location());
                continue;
            }
            throw new IllegalArgumentException("HTTP status rejected: " + response.statusCode());
        }
        throw new IllegalArgumentException("redirect hop limit exceeded (" + maxRedirects + ")");
    }

    static URI resolveRedirect(URI current, String locationHeader) {
        if (locationHeader == null || locationHeader.isBlank()) {
            throw new IllegalArgumentException("redirect missing Location header");
        }
        String trimmed = locationHeader.strip();
        if (trimmed.length() > 2048 || trimmed.chars().anyMatch(c -> c <= 32 || c == 127)) {
            throw new IllegalArgumentException("unsafe redirect Location");
        }
        URI resolved;
        try {
            resolved = current.resolve(trimmed);
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("malformed redirect Location", ex);
        }
        return validateUrl(resolved.toString());
    }

    static URI validateUrl(String url) {
        try {
            if (url == null || url.isBlank()) {
                throw new IllegalArgumentException("public HTTPS URL required");
            }
            URI u = URI.create(url);
            if (url.length() > 2048
                    || !"https".equalsIgnoreCase(u.getScheme())
                    || u.getHost() == null
                    || u.getHost().isBlank()
                    || u.getRawUserInfo() != null
                    || u.getRawFragment() != null
                    || (u.getPort() != -1 && u.getPort() != 443)
                    || url.chars().anyMatch(c -> c <= 32 || c == 127)) {
                throw new IllegalArgumentException("public HTTPS URL required");
            }
            return u;
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("public HTTPS URL required", ex);
        }
    }

    /**
     * Rejects non-public IPv4 and IPv6 addresses: private RFC1918, loopback, link-local / cloud
     * metadata (169.254.0.0/16 & fe80::/10), CGNAT (100.64.0.0/10), unspecified, multicast,
     * benchmark, IPv6 ULA, mapped/compatible, NAT64, 6to4, and Teredo.
     */
    static void requirePublic(InetAddress address) {
        if (address == null) {
            throw new IllegalArgumentException("non-public destination");
        }
        byte[] b = address.getAddress();
        int a = b[0] & 255;
        int c = b[1] & 255;
        boolean denied = address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress();
        if (b.length == 4) {
            denied |= a == 0
                    || a == 10
                    || a == 127
                    || (a == 169 && c == 254)
                    || (a == 172 && c >= 16 && c <= 31)
                    || (a == 192 && c == 168)
                    || (a == 100 && c >= 64 && c <= 127)
                    || a >= 224
                    || (a == 198 && (c == 18 || c == 19));
        } else {
            denied |= (a & 0xe0) != 0x20
                    || (a == 0x20 && c == 0x02)
                    || (a == 0x20 && c == 0x01 && b[2] == 0 && b[3] == 0);
        }
        if (denied) {
            throw new IllegalArgumentException("non-public destination");
        }
    }

    private static RawHttpResponse fetchPinned(URI uri, InetAddress address) throws IOException {
        try (Socket raw = new Socket()) {
            CompletableFuture.delayedExecutor(7, TimeUnit.SECONDS).execute(() -> {
                try {
                    raw.close();
                } catch (IOException ignored) {
                    // Forcibly close slow-drip connections past deadline.
                }
            });
            raw.connect(new InetSocketAddress(address, 443), TIMEOUT_MS);
            raw.setSoTimeout(TIMEOUT_MS);
            try (SSLSocket tls = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
                    .createSocket(raw, uri.getHost(), 443, true)) {
                SSLParameters parameters = tls.getSSLParameters();
                parameters.setEndpointIdentificationAlgorithm("HTTPS");
                tls.setSSLParameters(parameters);
                tls.setSoTimeout(TIMEOUT_MS);
                tls.startHandshake();
                String path = uri.getRawPath();
                if (path == null || path.isEmpty()) {
                    path = "/";
                }
                if (uri.getRawQuery() != null) {
                    path += "?" + uri.getRawQuery();
                }
                String requestHead = "GET " + path + " HTTP/1.0\r\n"
                        + "Host: " + uri.getHost() + "\r\n"
                        + "Accept: text/html, text/plain\r\n"
                        + "Accept-Encoding: identity\r\n"
                        + "Connection: close\r\n\r\n";
                tls.getOutputStream().write(requestHead.getBytes(StandardCharsets.US_ASCII));
                return parseRawResponse(tls.getInputStream());
            }
        }
    }

    static RawHttpResponse parseRawResponse(InputStream input) throws IOException {
        ByteArrayOutputStream header = new ByteArrayOutputStream();
        int state = 0;
        while (state < 4) {
            int c = input.read();
            if (c < 0 || header.size() >= 16_384) {
                throw new IOException("invalid headers");
            }
            header.write(c);
            state = switch (state) {
                case 0 -> c == '\r' ? 1 : 0;
                case 1 -> c == '\n' ? 2 : 0;
                case 2 -> c == '\r' ? 3 : 0;
                default -> c == '\n' ? 4 : 0;
            };
        }
        String[] lines = header.toString(StandardCharsets.US_ASCII).split("\r\n");
        if (lines.length == 0 || !lines[0].matches("HTTP/1\\.[01] [0-9]{3}(?: .*)?")) {
            throw new IOException("invalid status line");
        }
        int statusCode = Integer.parseInt(lines[0].substring(9, 12));
        String location = null;
        String contentType = null;
        long length = -1;
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon < 1) {
                throw new IOException("invalid header");
            }
            String name = lines[i].substring(0, colon).toLowerCase(Locale.ROOT);
            String value = lines[i].substring(colon + 1).strip();
            if (name.equals("location")) {
                location = value;
            } else if (name.equals("content-type")) {
                contentType = value;
            } else if (name.equals("transfer-encoding")
                    || (name.equals("content-encoding") && !value.equalsIgnoreCase("identity"))) {
                throw new IOException("unsupported encoding");
            } else if (name.equals("content-length")) {
                try {
                    length = Long.parseLong(value);
                } catch (NumberFormatException ex) {
                    throw new IOException("invalid length", ex);
                }
                if (length < 0 || length > MAX_BYTES) {
                    throw new IOException("website too large");
                }
            }
        }
        if (REDIRECT_STATUSES.contains(statusCode)) {
            return new RawHttpResponse(statusCode, location, contentType, new byte[0]);
        }
        if (statusCode != 200) {
            return new RawHttpResponse(statusCode, null, contentType, new byte[0]);
        }
        if (contentType == null || !contentType.toLowerCase(Locale.ROOT).matches("text/(html|plain)(;.*)?")) {
            throw new IOException("unsupported content type");
        }
        byte[] body = input.readNBytes(MAX_BYTES + 1);
        if (body.length > MAX_BYTES || (length >= 0 && body.length != length)) {
            throw new IOException("invalid body length");
        }
        return new RawHttpResponse(statusCode, null, contentType, body);
    }

    static String plainText(String html) throws IOException {
        StringBuilder text = new StringBuilder();
        new ParserDelegator().parse(new StringReader(html), new HTMLEditorKit.ParserCallback() {
            int hidden;

            boolean ignored(HTML.Tag t) {
                return t == HTML.Tag.SCRIPT || t == HTML.Tag.STYLE || t == HTML.Tag.HEAD;
            }

            @Override
            public void handleStartTag(HTML.Tag t, MutableAttributeSet a, int pos) {
                if (ignored(t)) {
                    hidden++;
                }
            }

            @Override
            public void handleEndTag(HTML.Tag t, int pos) {
                if (ignored(t) && hidden > 0) {
                    hidden--;
                }
            }

            @Override
            public void handleText(char[] data, int pos) {
                if (hidden == 0 && text.length() < MAX_TEXT) {
                    text.append(' ');
                    text.append(data, 0, Math.min(data.length, MAX_TEXT - text.length()));
                }
            }
        }, true);
        return text.toString().replaceAll("[\\p{Cntrl}\\s]+", " ").strip();
    }

    private static int clampRedirects(int value) {
        if (value < 0) {
            return 0;
        }
        return Math.min(value, MAX_REDIRECT_CAP);
    }
}
