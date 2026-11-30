package com.opencrm.ai.selection.execution;

import com.opencrm.ai.llm.LegacyTextClient;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.function.Supplier;

/** Prevents direct Azure calls from bypassing opt-in policy execution. Never sends requests. */
final class UnavailableLegacyChatClient implements LegacyTextClient {
    static final String REASON = "LEGACY_AI_WORKFLOW_NOT_QUALIFIED";

    @Override
    public String generate(String systemPrompt, List<String> userMessages) {
        throw new ExecutionTypes.Unavailable(REASON);
    }

    @Override
    public String generateOrEmpty(String systemPrompt, List<String> userMessages) {
        throw new ExecutionTypes.Unavailable(REASON);
    }

    @Override
    public Supplier<String> generateDeferred(String systemPrompt, List<String> userMessages) {
        throw new ExecutionTypes.Unavailable(REASON);
    }

    @Override
    public Flux<String> stream(String systemPrompt, List<String> userMessages) {
        return Flux.error(new ExecutionTypes.Unavailable(REASON));
    }

    @Override
    public Flux<TextChunk> streamChunks(String systemPrompt, List<String> userMessages) {
        return Flux.error(new ExecutionTypes.Unavailable(REASON));
    }
}
