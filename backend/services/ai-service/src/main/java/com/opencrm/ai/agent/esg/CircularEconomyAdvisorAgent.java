package com.opencrm.ai.agent.esg;

import com.opencrm.ai.agent.AgentRequest;
import com.opencrm.ai.agent.AgentResponse;
import com.opencrm.ai.agent.CpqAgent;
import com.opencrm.ai.llm.LegacyTextClient;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Map;

@Service("cpq-agent-D-2")
public class CircularEconomyAdvisorAgent implements CpqAgent {

    private final LegacyTextClient textClient;

    public CircularEconomyAdvisorAgent(LegacyTextClient textClient) {
        this.textClient = textClient;
    }

    @Override
    public String getAgentId() {
        return "cpq-agent-D-2";
    }

    @Override
    public String getName() {
        return "Circular Economy Advisor";
    }

    @Override
    public String getDescription() {
        return "Take-back routing, refurbishment valuation, end-of-life logistics";
    }

    @Override
    public AgentResponse invoke(AgentRequest request) {
        try {
            String output = textClient.generate(request.getSystemPrompt(), userMessages(request));

            return new AgentResponse() {
                @Override
                public boolean isSuccess() { return true; }
                @Override
                public String getOutput() { return output; }
                @Override
                public Map<String, Object> getMetadata() { return Map.of("autonomy", "Automated"); }
            };
        } catch (Exception e) {
            return new AgentResponse() {
                @Override
                public boolean isSuccess() { return false; }
                @Override
                public String getOutput() { return "Error executing Circular Economy Advisor: " + e.getMessage(); }
                @Override
                public Map<String, Object> getMetadata() { return Map.of("autonomy", "Automated", "error", true); }
            };
        }
    }

    @Override
    public Flux<String> stream(AgentRequest request) {
        try {
            return textClient.stream(request.getSystemPrompt(), userMessages(request))
                    .onErrorResume(e -> Flux.just("Error streaming Circular Economy Advisor: " + e.getMessage()));
        } catch (Exception e) {
            return Flux.just("Error streaming Circular Economy Advisor: " + e.getMessage());
        }
    }

    private List<String> userMessages(AgentRequest request) {
        List<String> messages = request.getMessages();
        if (messages == null || messages.isEmpty()) {
            return List.of("Execute Circular Economy Advisor task based on the provided context.");
        }
        return messages;
    }
}
