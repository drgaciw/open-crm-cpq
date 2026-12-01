package com.opencrm.ai.agent.intelligence;

import com.opencrm.ai.agent.AgentRequest;
import com.opencrm.ai.agent.AgentResponse;
import com.opencrm.ai.agent.CpqAgent;
import com.opencrm.ai.llm.LegacyTextClient;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Map;

@Service("cpq-agent-028")
public class RenewalOpportunityDetectionAgent implements CpqAgent {

    private final LegacyTextClient textClient;

    public RenewalOpportunityDetectionAgent(LegacyTextClient textClient) {
        this.textClient = textClient;
    }

    @Override
    public String getAgentId() {
        return "cpq-agent-028";
    }

    @Override
    public String getName() {
        return "Renewal Opportunity Detection Agent";
    }

    @Override
    public String getDescription() {
        return "Identifying upcoming renewals and assessing risk";
    }

    @Override
    public AgentResponse invoke(AgentRequest request) {
        String output = textClient.generate(request.getSystemPrompt(), userMessages(request));

        return new AgentResponse() {
            @Override
            public boolean isSuccess() { return true; }
            @Override
            public String getOutput() { return output; }
            @Override
            public Map<String, Object> getMetadata() { return Map.of("autonomy", "Automated"); }
        };
    }

    @Override
    public Flux<String> stream(AgentRequest request) {
        return textClient.stream(request.getSystemPrompt(), userMessages(request));
    }

    private List<String> userMessages(AgentRequest request) {
        List<String> messages = request.getMessages();
        if (messages == null) {
            return List.of("Analyze upcoming renewal risks and opportunities.");
        }
        return messages;
    }
}
