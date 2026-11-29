package com.opencrm.ai.agent.intelligence;

import com.opencrm.ai.agent.AgentRequest;
import com.opencrm.ai.agent.AgentResponse;
import com.opencrm.ai.agent.CpqAgent;
import com.opencrm.ai.llm.LegacyTextClient;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service("cpq-agent-029")
public class UpgradeDowngradePathAgent implements CpqAgent {

    private static final String DEFAULT_SYSTEM_PROMPT =
            "You are an AI assistant that suggests upgrade and downgrade paths for customer subscriptions at renewal.";

    private final LegacyTextClient textClient;

    public UpgradeDowngradePathAgent(LegacyTextClient textClient) {
        this.textClient = textClient;
    }

    @Override
    public String getAgentId() {
        return "cpq-agent-029";
    }

    @Override
    public String getName() {
        return "Upgrade/Downgrade Path Agent";
    }

    @Override
    public String getDescription() {
        return "Identify upgrade/downgrade opportunities for customers";
    }

    private String systemPrompt(AgentRequest request) {
        if (request.getSystemPrompt() != null && !request.getSystemPrompt().isEmpty()) {
            return request.getSystemPrompt();
        }
        return DEFAULT_SYSTEM_PROMPT;
    }

    private List<String> userMessages(AgentRequest request) {
        List<String> messages = new ArrayList<>();
        if (request.getMessages() != null) {
            messages.addAll(request.getMessages());
        }

        if (request.getContext() != null && !request.getContext().isEmpty()) {
            String contextStr = request.getContext().entrySet().stream()
                .map(e -> e.getKey() + ": " + e.getValue())
                .collect(Collectors.joining("\n"));
            messages.add("Context:\n" + contextStr);
        }

        return messages;
    }

    @Override
    public AgentResponse invoke(AgentRequest request) {
        final String finalOutput = textClient.generateOrEmpty(systemPrompt(request), userMessages(request));

        return new AgentResponse() {
            @Override
            public boolean isSuccess() { return true; }
            @Override
            public String getOutput() { return finalOutput; }
            @Override
            public Map<String, Object> getMetadata() { return Map.of("autonomy", "Automated", "model", "azure-openai"); }
        };
    }

    @Override
    public Flux<String> stream(AgentRequest request) {
        return textClient.stream(systemPrompt(request), userMessages(request))
                .filter(content -> !content.isEmpty());
    }
}
