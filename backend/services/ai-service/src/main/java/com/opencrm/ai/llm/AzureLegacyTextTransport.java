package com.opencrm.ai.llm;

import com.openai.client.OpenAIClient;
import com.openai.models.chat.completions.ChatCompletion;
import com.openai.models.chat.completions.ChatCompletionChunk;
import com.openai.models.chat.completions.ChatCompletionCreateParams;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/** Preserves the text and chunk semantics of the Spring AI 0.8 Azure client. */
final class AzureLegacyTextTransport implements LegacyTextClient {

    private final OpenAIClient client;
    private final AzureLegacyChatOptions options;
    private final AzureLegacyTools tools;

    AzureLegacyTextTransport(OpenAIClient client, AzureLegacyChatOptions options, AzureLegacyTools tools) {
        this.client = client;
        this.options = options;
        this.tools = tools;
    }

    @Override
    public String generate(String systemPrompt, List<String> userMessages) {
        return firstText(complete(systemPrompt, userMessages));
    }

    @Override
    public String generateOrEmpty(String systemPrompt, List<String> userMessages) {
        var choices = complete(systemPrompt, userMessages).choices();
        if (choices.isEmpty()) {
            return "";
        }
        var choice = choices.getFirst();
        var output = choice._message();
        return output.isMissing() || output.isNull() ? "" : choice.message().content().orElse(null);
    }

    @Override
    public Supplier<String> generateDeferred(String systemPrompt, List<String> userMessages) {
        var response = complete(systemPrompt, userMessages);
        return () -> firstText(response);
    }

    private ChatCompletion complete(String systemPrompt, List<String> userMessages) {
        var request = request(systemPrompt, userMessages);
        while (true) {
            var response = client.chat().completions().create(request);
            if (response.choices().isEmpty()) {
                return response;
            }
            var choice = response.choices().getFirst();
            if (!ChatCompletion.Choice.FinishReason.TOOL_CALLS.equals(choice._finishReason().asKnown().orElse(null))) {
                return response;
            }
            // Match the legacy follow-up: keep request options/history, and omit tool definitions.
            var followUp = options.request().messages(request.messages());
            tools.appendToolReplies(choice.message(), followUp);
            request = followUp.build();
        }
    }

    private static String firstText(ChatCompletion response) {
        var choices = response.choices();
        // The old adapter dereferenced ChatResponse.getResult(), which returned null for no choices.
        var first = Objects.requireNonNull(choices.isEmpty() ? null : choices.getFirst(),
                "Azure OpenAI response did not contain a chat choice");
        return first.message().content().orElse(null);
    }

    @Override
    public Flux<String> stream(String systemPrompt, List<String> userMessages) {
        return streamChunks(systemPrompt, userMessages)
                .filter(chunk -> chunk.text() != null)
                .map(textChunk -> textChunk.text());
    }

    @Override
    public Flux<TextChunk> streamChunks(String systemPrompt, List<String> userMessages) {
        // Open eagerly as the old Azure transport did. Reactor closes the Java stream on
        // completion, failure or cancellation, which also closes the SDK response.
        var response = client.chat().completions().createStreaming(request(systemPrompt, userMessages));
        try {
            var chunks = response.stream()
                    .skip(1)
                    .flatMap(chunk -> chunk.choices().stream())
                    .map(AzureLegacyTextTransport::textChunk)
                    .onClose(response::close);
            return Flux.fromStream(chunks);
        } catch (RuntimeException | Error failure) {
            response.close();
            throw failure;
        }
    }

    private static TextChunk textChunk(ChatCompletionChunk.Choice choice) {
        var delta = choice._delta();
        return new TextChunk(delta.isMissing() || delta.isNull() ? null : choice.delta().content().orElse(null));
    }

    private ChatCompletionCreateParams request(String systemPrompt, List<String> userMessages) {
        var builder = options.request();
        if (systemPrompt != null && !systemPrompt.isEmpty()) {
            builder.addSystemMessage(systemPrompt);
        }
        for (String userMessage : userMessages) {
            builder.addUserMessage(Objects.requireNonNull(userMessage, "'content' cannot be null."));
        }
        tools.advertise(builder);
        return builder.build();
    }
}
