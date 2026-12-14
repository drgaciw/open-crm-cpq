package com.opencrm.ai.llm;

import com.openai.errors.UnexpectedStatusCodeException;
import com.openai.errors.OpenAIInvalidDataException;
import com.openai.errors.RateLimitException;
import com.openai.errors.SseException;
import com.opencrm.ai.agent.DefaultAgentRequest;
import com.opencrm.ai.agent.orchestration.DealStrategistAgent;
import com.openai.errors.UnauthorizedException;
import okhttp3.MediaType;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import okio.BufferedSource;
import okio.ForwardingSource;
import okio.Okio;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Description;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.IntFunction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AzureLegacyTextTransportTest {

    private static final String ENDPOINT = "https://fixture.invalid/azure-proxy/";
    private static final String VERSION = "2024-02-15-preview";
    private static final String DEPLOYMENT = "test-deployment";
    private static final String KEY = "synthetic-api-key";
    private static final String SUCCESS = completion(choice("{\"role\":\"assistant\",\"content\":\"ok\"}"));
    private static final String TOOL_CALL = JsonMapper.shared().writeValueAsString(Map.of(
            "id", "fixture-call", "type", "function",
            "function", Map.of("name", "fixtureLookup", "arguments", "{\"sku\":\"DEMO\"}")));
    private static final String TOOL_COMPLETION = completion(
            "{\"index\":0,\"finish_reason\":\"tool_calls\",\"message\":{\"role\":\"assistant\",\"content\":null,\"tool_calls\":["
            + TOOL_CALL + "]}}");
    private static final String STREAM = event(List.of(delta("{\"content\":\"ignored-first\"}")))
            + event(List.of())
            + event(List.of(delta("{\"content\":null}"), delta("{}")))
            + event(List.of(delta("null"), "{\"index\":0,\"finish_reason\":null}"))
            + event(List.of(delta("{\"content\":\"\"}"), delta("{\"content\":\" \"}"), delta("{\"content\":\"ok\"}")))
            + "data: [DONE]\n\n";

    @Test
    void sendsLegacyUrlKeyDeploymentOrderedMessagesAndTemperature() {
        var fixture = new Fixture(SUCCESS, 200, false);
        assertThat(fixture.transport.generate("  system  ", List.of("first", "", "  ", "last"))).isEqualTo("ok");
        fixture.assertLegacyRequest();
        var body = JsonMapper.shared().readTree(fixture.bodies.getFirst());
        assertThat(body.path("temperature").doubleValue()).isEqualTo(0.7);
        var messages = body.path("messages");
        assertThat(messages).extracting(node -> node.path("role").stringValue())
                .containsExactly("system", "user", "user", "user", "user");
        assertThat(messages).extracting(node -> node.path("content").stringValue())
                .containsExactly("  system  ", "first", "", "  ", "last");
    }

    @Test
    void preservesNullMissingEmptyAndNoChoiceSyncBehavior() {
        var nullText = new Fixture(completion(choice("{\"role\":\"assistant\",\"content\":null}")), 200, false);
        assertThat(nullText.transport.generate(null, List.of("fixture"))).isNull();
        var missingText = new Fixture(completion(choice("{\"role\":\"assistant\"}")), 200, false);
        assertThat(missingText.transport.generate("", List.of("fixture"))).isNull();
        var emptyText = new Fixture(completion(choice("{\"role\":\"assistant\",\"content\":\"\"}")), 200, false);
        assertThat(emptyText.transport.generate(null, List.of())).isEmpty();
        var noChoices = new Fixture(completion(), 200, false);
        assertThatThrownBy(() -> noChoices.transport.generate(null, List.of()))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("Azure OpenAI response did not contain a chat choice");
        assertThat(new DealStrategistAgent(noChoices.transport).invoke(DefaultAgentRequest.of("fixture")).getOutput())
                .isEqualTo("Error executing Deal Strategist: Azure OpenAI response did not contain a chat choice");
    }

    @Test
    void onlyMissingChoiceReturnsEmptyWhenNullTextIsPresent() {
        var absent = new Fixture(completion(), 200, false);
        assertThat(absent.transport.generateOrEmpty(null, List.of("fixture"))).isEmpty();
        var present = new Fixture(completion(choice("{\"role\":\"assistant\",\"content\":null}")), 200, false);
        assertThat(present.transport.generateOrEmpty(null, List.of("fixture"))).isNull();
        var missingMessage = new Fixture(completion("{\"index\":0,\"finish_reason\":\"stop\"}"), 200, false);
        assertThat(missingMessage.transport.generateOrEmpty(null, List.of("fixture"))).isEmpty();
    }

    @Test
    void deferredGenerationInvokesProviderAndDefersReadingFirstChoice() {
        var noChoices = new Fixture(completion(), 200, false);
        var output = noChoices.transport.generateDeferred(null, List.of("fixture"));
        assertThat(noChoices.requests).hasSize(1);
        assertThatThrownBy(output::get).isInstanceOf(NullPointerException.class);

        var success = new Fixture(SUCCESS, 200, false);
        var validOutput = success.transport.generateDeferred(null, List.of("fixture"));
        assertThat(success.requests).hasSize(1);
        assertThat(validOutput.get()).isEqualTo("ok");
        assertThat(validOutput.get()).isEqualTo("ok");
        assertThat(success.requests).hasSize(1);
    }

    @Test
    void opensStreamEagerlySkipsFirstRawEventPreservesAllSubsequentChoicesAndCloses() {
        var fixture = new Fixture(STREAM, 200, true);
        var chunks = fixture.transport.streamChunks("", List.of("fixture"));
        assertThat(fixture.requests).hasSize(1);
        assertThat(fixture.closed).isFalse();
        assertThat(chunks.collectList().block(Duration.ofSeconds(5)))
                .extracting(textChunk -> textChunk.text())
                .containsExactly(null, null, null, null, "", " ", "ok");
        assertThat(fixture.closed).isTrue();
        fixture.assertLegacyRequest();
        assertThat(JsonMapper.shared().readTree(fixture.bodies.getFirst()).path("stream").asBoolean()).isTrue();
    }

    @Test
    void ordinaryStreamDropsNullKeepsExplicitEmptyAndClosesOnCancel() {
        var fixture = new Fixture(STREAM, 200, true);
        var text = fixture.transport.stream(null, List.of("fixture"));
        assertThat(text.take(1).collectList().block(Duration.ofSeconds(5))).containsExactly("");
        assertThat(fixture.closed).isTrue();
    }

    @Test
    void closesOnStreamParseErrorAndKeepsHttpErrorsEager() {
        var streamError = new Fixture(event(List.of(delta("{}"))) + "data: {\"error\":{\"message\":\"bad stream\"}}\n\n",
                200, true);
        var chunks = streamError.transport.streamChunks(null, List.of("fixture"));
        assertThatThrownBy(() -> chunks.collectList().block(Duration.ofSeconds(5))).isInstanceOf(SseException.class);
        assertThat(streamError.closed).isTrue();

        var httpError = new Fixture("{\"error\":{\"message\":\"denied\"}}", 401, false);
        assertThatThrownBy(() -> httpError.transport.streamChunks(null, List.of("fixture")))
                .isInstanceOf(UnauthorizedException.class);
        assertThat(httpError.closed).isTrue();
    }

    @Test
    void rejectsMalformedDeltaAndClosesTheStream() {
        var fixture = new Fixture(event(List.of(delta("{}"))) + event(List.of(delta("\"invalid\""))), 200, true);
        var chunks = fixture.transport.streamChunks(null, List.of("fixture"));
        assertThatThrownBy(() -> chunks.collectList().block(Duration.ofSeconds(5)))
                .isInstanceOf(OpenAIInvalidDataException.class);
        assertThat(fixture.closed).isTrue();
    }

    @Test
    void nullUserIsRejectedBeforeProviderIo() {
        var fixture = new Fixture(SUCCESS, 200, false);
        var input = Collections.<String>singletonList(null);
        assertThatThrownBy(() -> fixture.transport.generate(null, input))
                .isInstanceOf(NullPointerException.class).hasMessage("'content' cannot be null.");
        assertThatThrownBy(() -> fixture.transport.streamChunks(null, input))
                .isInstanceOf(NullPointerException.class).hasMessage("'content' cannot be null.");
        assertThat(fixture.requests).isEmpty();
    }

    @Test
    void forwardsSupportedLegacyOptionsOnlyWhenSet() {
        var options = new AzureLegacyChatOptions(DEPLOYMENT, 0.2, 80L, Map.of("42", -2),
                List.of("STOP"), 0.9, 0.1, 0.3, 2L, "fixture-user", null);
        var fixture = new Fixture(SUCCESS, 200, false, options, new MockEnvironment());
        fixture.transport.generate(null, List.of("fixture"));

        var body = JsonMapper.shared().readTree(fixture.bodies.getFirst());
        assertThat(body.path("temperature").asDouble()).isEqualTo(0.2);
        assertThat(body.path("max_tokens").asLong()).isEqualTo(80);
        assertThat(body.path("logit_bias").path("42").asInt()).isEqualTo(-2);
        assertThat(body.path("stop").path(0).asString()).isEqualTo("STOP");
        assertThat(body.path("top_p").asDouble()).isEqualTo(0.9);
        assertThat(body.path("frequency_penalty").asDouble()).isEqualTo(0.1);
        assertThat(body.path("presence_penalty").asDouble()).isEqualTo(0.3);
        assertThat(body.path("n").asLong()).isEqualTo(2);
        assertThat(body.path("user").asString()).isEqualTo("fixture-user");

        var defaults = new Fixture(SUCCESS, 200, false);
        defaults.transport.generate(null, List.of("fixture"));
        var defaultBody = JsonMapper.shared().readTree(defaults.bodies.getFirst());
        assertThat(defaultBody.has("max_tokens")).isFalse();
        assertThat(defaultBody.has("tools")).isFalse();
    }

    @Test
    void honorsLegacyRequestCountAndTimeoutControlsAndDoesNotRetryConflicts() {
        var environment = new MockEnvironment()
                .withProperty("AZURE_REQUEST_RETRY_COUNT", "1")
                .withProperty("AZURE_REQUEST_CONNECT_TIMEOUT", "1234")
                .withProperty("AZURE_REQUEST_RESPONSE_TIMEOUT", "2345")
                .withProperty("AZURE_REQUEST_READ_TIMEOUT", "3456")
                .withProperty("AZURE_REQUEST_WRITE_TIMEOUT", "4567");
        var response = "{\"error\":{\"message\":\"retry fixture\"}}";
        var limited = new Fixture(response, 429, false, defaultOptions(), environment);
        assertThatThrownBy(() -> limited.transport.generate(null, List.of("fixture")))
                .isInstanceOf(RateLimitException.class);
        assertThat(limited.requests).hasSize(2);
        assertThat(limited.timeouts).containsOnly(List.of(1234, 2345, 4567));

        var conflict = new Fixture(response, 409, false, defaultOptions(), environment);
        assertThatThrownBy(() -> conflict.transport.generate(null, List.of("fixture"))).isInstanceOf(UnexpectedStatusCodeException.class);
        assertThat(conflict.requests).hasSize(1);
        assertThat(conflict.bodyTimeoutNanos.get()).isEqualTo(3_456_000_000L);
    }

    @Test
    void doesNotFollow302OrCrossOrigin307OrForwardAzureKey() throws Exception {
        var redirectTarget = new AtomicInteger();
        var upstreamHits = new AtomicInteger();
        var target = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var codes = new AtomicInteger(302);
        target.createContext("/", exchange -> {
            redirectTarget.incrementAndGet();
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        upstream.createContext("/", exchange -> {
            upstreamHits.incrementAndGet();
            assertThat(exchange.getRequestHeaders().getFirst("api-key")).isEqualTo(KEY);
            exchange.getResponseHeaders().add("Location", "http://127.0.0.1:" + target.getAddress().getPort() + "/redirect");
            exchange.sendResponseHeaders(codes.get(), -1);
            exchange.close();
        });
        target.start();
        upstream.start();
        var client = AzureLegacyTextConfiguration.azureClient(
                "http://127.0.0.1:" + upstream.getAddress().getPort(), KEY, VERSION, new MockEnvironment()).build();
        try {
            var transport = new AzureLegacyTextTransport(client, defaultOptions(), new AzureLegacyTools(Map.of()));
            for (int code : List.of(302, 307)) {
                codes.set(code);
                assertThatThrownBy(() -> transport.generate(null, List.of("fixture")))
                        .isInstanceOf(com.openai.errors.OpenAIException.class);
            }
            assertThat(upstreamHits).hasValue(2);
            assertThat(redirectTarget).hasValue(0);
        } finally {
            client.close();
            upstream.stop(0);
            target.stop(0);
        }
    }

    @Test
    void configuredFunctionsReplayOnlyInSyncAndKeepToolIdsOnHttpRetry() {
        try (var context = new AnnotationConfigApplicationContext(FixtureTools.class)) {
            var tools = AzureLegacyTools.resolve(Set.of("fixtureLookup"), context);
            var streamBody = event(List.of()) + event(List.of(delta("{\"tool_calls\":[" + TOOL_CALL + "]}")))
                    + "data: [DONE]\n\n";
            var fixture = new Fixture(requestNumber -> switch (requestNumber) {
                case 1 -> new FixtureResponse(TOOL_COMPLETION, 200, false);
                case 2 -> new FixtureResponse("{\"error\":{\"message\":\"retry transport only\"}}", 429, false);
                case 3 -> new FixtureResponse(SUCCESS, 200, false);
                case 4 -> new FixtureResponse(streamBody, 200, true);
                default -> throw new AssertionError("Unexpected provider call");
            }, defaultOptions(), new MockEnvironment().withProperty("AZURE_REQUEST_RETRY_COUNT", "1"), tools);

            assertThat(fixture.transport.generate(null, List.of("fixture"))).isEqualTo("ok");
            var executed = context.getBean(AtomicInteger.class);
            assertThat(executed).hasValue(1);
            var mapper = JsonMapper.shared();
            var first = mapper.readTree(fixture.bodies.getFirst());
            var function = first.path("tools").path(0).path("function");
            assertThat(function.path("name").asString()).isEqualTo("fixtureLookup");
            assertThat(function.path("description").asString()).isEqualTo("Look up a synthetic label");
            assertThat(function.path("parameters").path("properties").has("sku")).isTrue();

            var followUp = mapper.readTree(fixture.bodies.get(1));
            assertThat(followUp.has("tools")).isFalse();
            assertThat(followUp).isEqualTo(mapper.readTree(fixture.bodies.get(2)));
            var messages = followUp.path("messages");
            assertThat(messages).extracting(message -> message.path("role").asString())
                    .containsExactly("user", "assistant", "tool");
            assertThat(messages.path(1).path("content").asString()).isEmpty();
            assertThat(messages.path(1).path("tool_calls").path(0).path("id").asString()).isEqualTo("fixture-call");
            assertThat(messages.path(2).path("tool_call_id").asString()).isEqualTo("fixture-call");
            assertThat(mapper.readTree(messages.path(2).path("content").asString()).path("label").asString())
                    .isEqualTo("fixture:DEMO");

            assertThat(fixture.transport.streamChunks(null, List.of("fixture")).collectList().block(Duration.ofSeconds(5)))
                    .extracting(textChunk -> textChunk.text()).containsExactly((String) null);
            assertThat(executed).hasValue(1);
            assertThat(mapper.readTree(fixture.bodies.get(3)).path("tools")).isEqualTo(first.path("tools"));
        }
    }

    @Test
    void jsonEncodesStringFunctionResultLikeTheLegacyCallback() {
        try (var context = new AnnotationConfigApplicationContext(FixtureTools.class)) {
            var tools = AzureLegacyTools.resolve(Set.of("fixtureString"), context);
            var fixture = new Fixture(request -> new FixtureResponse(
                    request == 1 ? TOOL_COMPLETION.replace("fixtureLookup", "fixtureString") : SUCCESS, 200, false),
                    defaultOptions(), new MockEnvironment(), tools);
            assertThat(fixture.transport.generate(null, List.of("fixture"))).isEqualTo("ok");
            var reply = JsonMapper.shared().readTree(fixture.bodies.get(1)).path("messages").path(2).path("content");
            assertThat(reply.asString()).isEqualTo("\"fixture:DEMO\"");
        }
    }

    @Test
    void rejectsUnsolicitedToolsAndChecksTheEntireConfiguredCallBatchBeforeDispatch() {
        var unsolicited = new Fixture(TOOL_COMPLETION, 200, false);
        assertThatThrownBy(() -> unsolicited.transport.generate(null, List.of("fixture")))
                .isInstanceOf(IllegalStateException.class).hasMessage("Azure OpenAI requested a tool that is not configured");

        try (var context = new AnnotationConfigApplicationContext(FixtureTools.class)) {
            var tools = AzureLegacyTools.resolve(Set.of("fixtureLookup"), context);
            var mixed = completion("{\"index\":0,\"finish_reason\":\"tool_calls\",\"message\":{\"role\":\"assistant\",\"tool_calls\":["
                    + TOOL_CALL + "," + TOOL_CALL.replace("fixtureLookup", "unregistered").replace("fixture-call", "other-id") + "]}}");
            var fixture = new Fixture(_ -> new FixtureResponse(mixed, 200, false), defaultOptions(),
                    new MockEnvironment(), tools);
            assertThatThrownBy(() -> fixture.transport.generate(null, List.of("fixture")))
                    .isInstanceOf(IllegalStateException.class).hasMessage("Azure OpenAI requested a tool that is not configured");
            assertThat(context.getBean(AtomicInteger.class)).hasValue(0);
            assertThat(fixture.requests).hasSize(1);
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class FixtureTools {
        @Bean
        AtomicInteger toolCalls() {
            return new AtomicInteger();
        }

        @Bean
        @Description("Look up a synthetic text label")
        Function<FixtureInput, String> fixtureString() {
            return input -> "fixture:" + input.sku();
        }

        @Bean
        @Description("Look up a synthetic label")
        Function<FixtureInput, FixtureOutput> fixtureLookup(AtomicInteger toolCalls) {
            return input -> {
                toolCalls.incrementAndGet();
                return new FixtureOutput("fixture:" + input.sku());
            };
        }
    }

    record FixtureInput(String sku) {}

    record FixtureOutput(String label) {}

    private record FixtureResponse(String body, int status, boolean stream) {}

    private static AzureLegacyChatOptions defaultOptions() {
        return new AzureLegacyChatOptions(DEPLOYMENT, 0.7, null, null, null, null, null, null, null, null, null);
    }

    private static String choice(String message) {
        return "{\"index\":0,\"message\":" + message + ",\"finish_reason\":\"stop\"}";
    }

    private static String delta(String message) {
        return "{\"index\":0,\"delta\":" + message + ",\"finish_reason\":null}";
    }

    private static String completion(String... choices) {
        return "{\"id\":\"fixture\",\"object\":\"chat.completion\",\"created\":100,\"model\":\"fixture\","
                + "\"choices\":[" + String.join(",", choices) + "]}";
    }

    private static String event(List<String> choices) {
        return "data: {\"id\":\"fixture\",\"object\":\"chat.completion.chunk\",\"created\":100,\"model\":\"fixture\","
                + "\"choices\":[" + String.join(",", choices) + "]}\n\n";
    }

    private static final class Fixture {
        final List<Request> requests = new CopyOnWriteArrayList<>();
        final List<String> bodies = new CopyOnWriteArrayList<>();
        final List<List<Integer>> timeouts = new CopyOnWriteArrayList<>();
        final AtomicBoolean closed = new AtomicBoolean();
        final AtomicLong bodyTimeoutNanos = new AtomicLong();
        final AzureLegacyTextTransport transport;

        Fixture(String response, int status, boolean stream) {
            this(response, status, stream, defaultOptions(), new MockEnvironment());
        }

        Fixture(String response, int status, boolean stream, AzureLegacyChatOptions options,
                MockEnvironment environment) {
            this(_ -> new FixtureResponse(response, status, stream), options,
                    environment, new AzureLegacyTools(Map.of()));
        }

        Fixture(IntFunction<FixtureResponse> responseFor, AzureLegacyChatOptions options,
                MockEnvironment environment, AzureLegacyTools tools) {
            var client = AzureLegacyTextConfiguration.azureClient(ENDPOINT, KEY, VERSION, environment)
                    .addInterceptor(chain -> {
                timeouts.add(List.of(chain.connectTimeoutMillis(), chain.readTimeoutMillis(), chain.writeTimeoutMillis()));
                var request = chain.request();
                var body = new Buffer();
                request.body().writeTo(body);
                requests.add(request);
                bodies.add(body.readUtf8());
                var response = responseFor.apply(requests.size());
                var payload = new Buffer();
                payload.writeUtf8(response.body());
                var source = Okio.buffer(new ForwardingSource(payload) {
                    private final okio.Timeout readTimeout = new okio.Timeout();

                    @Override
                    public okio.Timeout timeout() {
                        return readTimeout;
                    }

                    @Override
                    public void close() throws IOException {
                        closed.set(true);
                        bodyTimeoutNanos.set(timeout().timeoutNanos());
                        super.close();
                    }
                });
                var responseBody = new ResponseBody() {
                    @Override
                    public MediaType contentType() {
                        return MediaType.get(response.stream() ? "text/event-stream" : "application/json");
                    }

                    @Override
                    public long contentLength() {
                        return -1;
                    }

                    @Override
                    public BufferedSource source() {
                        return source;
                    }
                };
                return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                        .header("Retry-After", "0").header("X-Should-Retry", "true")
                        .code(response.status()).message("fixture").body(responseBody).build();
            }).build();
            this.transport = new AzureLegacyTextTransport(client, options, tools);
        }

        void assertLegacyRequest() {
            assertThat(requests).hasSize(1).allSatisfy(request -> {
                assertThat(request.url().host()).isEqualTo("fixture.invalid");
                assertThat(request.url().encodedPath()).isEqualTo("/azure-proxy/openai/deployments/test-deployment/chat/completions");
                assertThat(request.url().queryParameter("api-version")).isEqualTo(VERSION);
                assertThat(request.header("api-key")).isEqualTo(KEY);
                assertThat(request.header("Authorization")).isNull();
            });
        }
    }
}
