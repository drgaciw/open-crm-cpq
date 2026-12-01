package com.opencrm.ai.llm;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Objects;

@Component
@ConditionalOnProperty(name = "opencrm.ai.selection.execution-enabled", havingValue = "false", matchIfMissing = true)
public class SpringAiLlmAdapter implements LlmAdapter {

    private final LegacyTextClient textClient;

    public SpringAiLlmAdapter(LegacyTextClient textClient) {
        this.textClient = textClient;
    }

    @Override
    public String generate(String systemPrompt, String userMessage) {
        return textClient.generate(nonblankSystemPrompt(systemPrompt), List.of(Objects.requireNonNullElse(userMessage, "")));
    }

    @Override
    public Flux<String> stream(String systemPrompt, String userMessage) {
        return textClient.stream(nonblankSystemPrompt(systemPrompt), List.of(Objects.requireNonNullElse(userMessage, "")));
    }

    private String nonblankSystemPrompt(String systemPrompt) {
        return systemPrompt == null || systemPrompt.isBlank() ? null : systemPrompt;
    }
}
