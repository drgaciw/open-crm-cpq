package com.opencrm.ai.llm;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.ChatClient;
import org.springframework.ai.chat.ChatResponse;
import org.springframework.ai.chat.Generation;
import org.springframework.ai.chat.StreamingChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.prompt.Prompt;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SpringAiLegacyTextClientTest {

    private final ChatClient chatClient = mock(ChatClient.class);
    private final StreamingChatClient streamingChatClient = mock(StreamingChatClient.class);
    private final LegacyTextClient textClient = new SpringAiLegacyTextClient(chatClient, streamingChatClient);

    @Test
    void generateKeepsMessageRolesOrderAndUnmodifiedText() {
        when(chatClient.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation("generated text"))));

        assertThat(textClient.generate("  ", Arrays.asList("first", "", null, "last")))
                .isEqualTo("generated text");

        ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatClient).call(captor.capture());
        assertThat(captor.getValue().getInstructions()).extracting(Message::getMessageType)
                .containsExactly(MessageType.SYSTEM, MessageType.USER, MessageType.USER, MessageType.USER, MessageType.USER);
        assertThat(captor.getValue().getInstructions()).extracting(Message::getContent)
                .containsExactly("  ", "first", "", null, "last");
    }

    @Test
    void generateOrEmptyHandlesMissingResponseResultOutputAndNullContent() {
        Generation missingOutput = mock(Generation.class);
        Generation missingContent = mock(Generation.class);
        when(missingContent.getOutput()).thenReturn(mock(AssistantMessage.class));
        when(chatClient.call(any(Prompt.class)))
                .thenReturn(null)
                .thenReturn(new ChatResponse(List.of()))
                .thenReturn(new ChatResponse(List.of(missingOutput)))
                .thenReturn(new ChatResponse(List.of(missingContent)))
                .thenReturn(new ChatResponse(List.of(new Generation("ok"))));

        assertThat(textClient.generateOrEmpty(null, List.of("a"))).isEmpty();
        assertThat(textClient.generateOrEmpty("", List.of("b"))).isEmpty();
        assertThat(textClient.generateOrEmpty("sys", List.of("c"))).isEmpty();
        assertThat(textClient.generateOrEmpty("sys", List.of("d"))).isNull();
        assertThat(textClient.generateOrEmpty("sys", List.of("e"))).isEqualTo("ok");
    }

    @Test
    void generateDeferredCallsProviderEagerlyAndDefersContentDereference() {
        ChatResponse emptyResponse = new ChatResponse(List.of());
        when(chatClient.call(any(Prompt.class))).thenReturn(emptyResponse);

        Supplier<String> deferred = textClient.generateDeferred("sys", List.of("msg"));

        verify(chatClient).call(any(Prompt.class));
        assertThatThrownBy(deferred::get).isInstanceOf(NullPointerException.class);
    }

    @ParameterizedTest
    @NullAndEmptySource
    void streamOmitsMissingSystemTextAndSkipsOnlyMissingContent(String systemPrompt) {
        Generation missingOutput = mock(Generation.class);
        Generation missingContent = mock(Generation.class);
        when(missingContent.getOutput()).thenReturn(mock(AssistantMessage.class));
        IllegalStateException failure = new IllegalStateException("upstream error");
        when(streamingChatClient.stream(any(Prompt.class))).thenReturn(Flux.concat(
                Flux.just(new ChatResponse(List.of()), new ChatResponse(List.of(new Generation("first"))),
                        new ChatResponse(List.of(missingOutput)), new ChatResponse(List.of(new Generation(""))),
                        new ChatResponse(List.of(missingContent)), new ChatResponse(List.of(new Generation("last")))),
                Flux.error(failure)));

        StepVerifier.create(textClient.stream(systemPrompt, List.of("user message")))
                .expectNext("first", "", "last")
                .expectErrorMatches(error -> error == failure)
                .verify();

        ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
        verify(streamingChatClient).stream(captor.capture());
        assertThat(captor.getValue().getInstructions()).singleElement().satisfies(message -> {
            assertThat(message.getMessageType()).isEqualTo(MessageType.USER);
            assertThat(message.getContent()).isEqualTo("user message");
        });
    }

    @Test
    void streamChunksPreservesNullTextAndSkipsMissingOutput() {
        Generation missingOutput = mock(Generation.class);
        Generation missingContent = mock(Generation.class);
        when(missingContent.getOutput()).thenReturn(mock(AssistantMessage.class));
        when(streamingChatClient.stream(any(Prompt.class))).thenReturn(Flux.just(
                new ChatResponse(List.of()),
                new ChatResponse(List.of(missingOutput)),
                new ChatResponse(List.of(new Generation("first"))),
                new ChatResponse(List.of(new Generation(""))),
                new ChatResponse(List.of(missingContent)),
                new ChatResponse(List.of(new Generation("last")))));

        StepVerifier.create(textClient.streamChunks("sys", List.of("msg")))
                .expectNext(
                        new LegacyTextClient.TextChunk("first"),
                        new LegacyTextClient.TextChunk(""),
                        new LegacyTextClient.TextChunk(null),
                        new LegacyTextClient.TextChunk("last"))
                .verifyComplete();
    }
}
