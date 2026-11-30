package com.opencrm.ai.llm;

import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SpringAiLlmAdapterTest {

    private final LegacyTextClient textClient = mock(LegacyTextClient.class);
    private final SpringAiLlmAdapter adapter = new SpringAiLlmAdapter(textClient);

    @Test
    void generateKeepsNonblankSystemAndUserMessageAndReturnsContent() {
        when(textClient.generate("system rules", List.of("user task"))).thenReturn("adapter output");

        assertEquals("adapter output", adapter.generate("system rules", "user task"));
        verify(textClient).generate("system rules", List.of("user task"));
    }

    @Test
    void omitsBlankSystemAndKeepsEmptyUserForGenerateAndStream() {
        when(textClient.generate(null, List.of(""))).thenReturn("adapter output");
        when(textClient.stream(null, List.of(""))).thenReturn(Flux.just("first ", "second"));

        assertEquals("adapter output", adapter.generate("   ", null));
        StepVerifier.create(adapter.stream("   ", null))
                .expectNext("first ", "second")
                .verifyComplete();
    }
}
