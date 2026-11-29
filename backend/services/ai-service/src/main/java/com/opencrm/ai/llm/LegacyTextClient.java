package com.opencrm.ai.llm;

import reactor.core.publisher.Flux;

import java.util.List;

/**
 * Text generation for legacy workflows that have no qualified selection profile.
 * A nonempty system prompt precedes the user messages, which retain their order and content.
 */
public interface LegacyTextClient {

    String generate(String systemPrompt, List<String> userMessages);

    Flux<String> stream(String systemPrompt, List<String> userMessages);
}
