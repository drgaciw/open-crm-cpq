package com.opencrm.ai.agent.orchestration;

import com.opencrm.ai.agent.AgentRequest;
import com.opencrm.ai.agent.AgentResponse;
import com.opencrm.ai.agent.CpqAgent;
import com.opencrm.ai.llm.LegacyTextClient;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Map;

@Service("cpq-agent-03")
public class CommercialArchitectAgent implements CpqAgent {

    private final LegacyTextClient textClient;

    public CommercialArchitectAgent(LegacyTextClient textClient) {
        this.textClient = textClient;
    }

    @Override
    public String getAgentId() {
        return "cpq-agent-03";
    }

    @Override
    public String getName() {
        return "Commercial Architect";
    }

    @Override
    public String getDescription() {
        return "ASC 606/IFRS 15 revenue structuring, rebate tier optimization, contract term sequencing. Topology: Sequential Chain";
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
                public String getOutput() { return "Error executing Commercial Architect: " + e.getMessage(); }
                @Override
                public Map<String, Object> getMetadata() { return Map.of("autonomy", "Automated", "error", true); }
            };
        }
    }

    @Override
    public Flux<String> stream(AgentRequest request) {
        try {
            return textClient.stream(request.getSystemPrompt(), userMessages(request))
                    .onErrorResume(e -> Flux.just("Error streaming Commercial Architect: " + e.getMessage()));
        } catch (Exception e) {
            return Flux.just("Error streaming Commercial Architect: " + e.getMessage());
        }
    }

    private List<String> userMessages(AgentRequest request) {
        List<String> messages = request.getMessages();
        if (messages == null || messages.isEmpty()) {
            return List.of("Execute Commercial Architect task based on the provided context.");
        }
        return messages;
    }
}
