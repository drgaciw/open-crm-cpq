package com.opencrm.ai.llm;

import com.openai.core.JsonValue;
import com.openai.models.chat.completions.ChatCompletionCreateParams;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.Assert;

import java.util.List;
import java.util.Map;
import java.util.Set;

@ConfigurationProperties(prefix = "spring.ai.azure.openai.chat.options", ignoreUnknownFields = false)
record AzureLegacyChatOptions(
        @DefaultValue("gpt-4o") String deploymentName,
        @DefaultValue("0.7") double temperature,
        Long maxTokens,
        Map<String, Integer> logitBias,
        List<String> stop,
        Double topP,
        Double frequencyPenalty,
        Double presencePenalty,
        Long n,
        String user,
        Set<String> functions) {

    AzureLegacyChatOptions {
        Assert.hasText(deploymentName, "Azure OpenAI deployment must be set");
    }

    // Keep the old wire fields for the pinned Azure API version.
    @SuppressWarnings("deprecation")
    ChatCompletionCreateParams.Builder request() {
        var builder = ChatCompletionCreateParams.builder().model(deploymentName)
                .temperature(temperature).messages(List.of());
        if (maxTokens != null) {
            builder.maxTokens(maxTokens);
        }
        if (logitBias != null) {
            var bias = ChatCompletionCreateParams.LogitBias.builder();
            logitBias.forEach((token, score) -> bias.putAdditionalProperty(token, JsonValue.from(score)));
            builder.logitBias(bias.build());
        }
        if (stop != null) {
            builder.stopOfStrings(stop);
        }
        if (topP != null) {
            builder.topP(topP);
        }
        if (frequencyPenalty != null) {
            builder.frequencyPenalty(frequencyPenalty);
        }
        if (presencePenalty != null) {
            builder.presencePenalty(presencePenalty);
        }
        if (n != null) {
            builder.n(n);
        }
        if (user != null) {
            builder.user(user);
        }
        return builder;
    }
}
