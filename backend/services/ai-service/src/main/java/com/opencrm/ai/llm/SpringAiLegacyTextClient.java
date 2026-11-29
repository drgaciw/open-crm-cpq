package com.opencrm.ai.llm;

import org.springframework.ai.chat.ChatClient;
import org.springframework.ai.chat.ChatResponse;
import org.springframework.ai.chat.StreamingChatClient;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** Delegates to the legacy client beans selected by the current execution mode. */
@Component
public class SpringAiLegacyTextClient implements LegacyTextClient {

    private final ChatClient chatClient;
    private final StreamingChatClient streamingChatClient;

    public SpringAiLegacyTextClient(ChatClient chatClient, StreamingChatClient streamingChatClient) {
        this.chatClient = chatClient;
        this.streamingChatClient = streamingChatClient;
    }

    @Override
    public String generate(String systemPrompt, List<String> userMessages) {
        return chatClient.call(toPrompt(systemPrompt, userMessages))
                .getResult()
                .getOutput()
                .getContent();
    }

    @Override
    public String generateOrEmpty(String systemPrompt, List<String> userMessages) {
        ChatResponse response = chatClient.call(toPrompt(systemPrompt, userMessages));
        if (response != null && response.getResult() != null && response.getResult().getOutput() != null) {
            return response.getResult().getOutput().getContent();
        }
        return "";
    }

    @Override
    public Supplier<String> generateDeferred(String systemPrompt, List<String> userMessages) {
        ChatResponse response = chatClient.call(toPrompt(systemPrompt, userMessages));
        return () -> response.getResult().getOutput().getContent();
    }

    @Override
    public Flux<String> stream(String systemPrompt, List<String> userMessages) {
        return streamingChatClient.stream(toPrompt(systemPrompt, userMessages))
                .filter(response -> response.getResult() != null
                        && response.getResult().getOutput() != null
                        && response.getResult().getOutput().getContent() != null)
                .map(response -> response.getResult().getOutput().getContent());
    }

    @Override
    public Flux<TextChunk> streamChunks(String systemPrompt, List<String> userMessages) {
        return streamingChatClient.stream(toPrompt(systemPrompt, userMessages))
                .filter(response -> response.getResult() != null && response.getResult().getOutput() != null)
                .map(response -> new TextChunk(response.getResult().getOutput().getContent()));
    }

    private Prompt toPrompt(String systemPrompt, List<String> userMessages) {
        List<Message> messages = new ArrayList<>();
        if (systemPrompt != null && !systemPrompt.isEmpty()) {
            messages.add(new SystemMessage(systemPrompt));
        }
        for (String userMessage : userMessages) {
            messages.add(new UserMessage(userMessage));
        }
        return new Prompt(messages);
    }
}
