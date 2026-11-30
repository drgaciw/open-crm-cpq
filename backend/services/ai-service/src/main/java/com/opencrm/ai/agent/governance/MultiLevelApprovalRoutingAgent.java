package com.opencrm.ai.agent.governance;

import com.opencrm.ai.agent.AgentRequest;
import com.opencrm.ai.agent.AgentResponse;
import com.opencrm.ai.agent.CpqAgent;
import com.opencrm.ai.llm.LegacyTextClient;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Map;

@Service("cpq-agent-024")
public class MultiLevelApprovalRoutingAgent implements CpqAgent {

    private final LegacyTextClient textClient;

    public MultiLevelApprovalRoutingAgent(LegacyTextClient textClient) {
        this.textClient = textClient;
    }

    @Override
    public String getAgentId() {
        return "cpq-agent-024";
    }

    @Override
    public String getName() {
        return "Multi-Level Approval Routing Agent";
    }

    @Override
    public String getDescription() {
        return "Routing quotes for approval based on amount, discount, or margin";
    }

    @Override
    public AgentResponse invoke(AgentRequest request) {
        String systemPrompt = request.getSystemPrompt();
        if (systemPrompt != null && systemPrompt.isBlank()) {
            systemPrompt = null;
        }
        List<String> userMessages = request.getMessages() != null ? request.getMessages() : List.of();
        String outputContent = textClient.generate(systemPrompt, userMessages);

        return new AgentResponse() {
            @Override
            public boolean isSuccess() { return true; }
            @Override
            public String getOutput() { return outputContent; }
            @Override
            public Map<String, Object> getMetadata() {
                return Map.of(
                    "autonomy", "Automated"
                );
            }
        };
    }

    @Override
    public Flux<String> stream(AgentRequest request) {
        return Flux.just("Starting stream for Multi-Level Approval Routing Agent...", "Processing...", "Done");
    }
}
