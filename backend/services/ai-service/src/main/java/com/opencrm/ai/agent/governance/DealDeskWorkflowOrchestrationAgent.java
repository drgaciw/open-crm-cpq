package com.opencrm.ai.agent.governance;

import com.opencrm.ai.agent.AgentRequest;
import com.opencrm.ai.agent.AgentResponse;
import com.opencrm.ai.agent.CpqAgent;
import com.opencrm.ai.llm.LegacyTextClient;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Map;

@Service("cpq-agent-037")
public class DealDeskWorkflowOrchestrationAgent implements CpqAgent {

    private final LegacyTextClient textClient;

    public DealDeskWorkflowOrchestrationAgent(LegacyTextClient textClient) {
        this.textClient = textClient;
    }

    @Override
    public String getAgentId() {
        return "cpq-agent-037";
    }

    @Override
    public String getName() {
        return "Deal Desk Workflow Orchestration Agent";
    }

    @Override
    public String getDescription() {
        return "Orchestrate deal desk workflows and approval processes";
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
                public Map<String, Object> getMetadata() { return Map.of("autonomy", "Semi-autonomous"); }
            };
        } catch (Exception e) {
            String errorMsg = "Error invoking Deal Desk Workflow Orchestration Agent: " + e.getMessage();
            return new AgentResponse() {
                @Override
                public boolean isSuccess() { return false; }
                @Override
                public String getOutput() { return errorMsg; }
                @Override
                public Map<String, Object> getMetadata() { return Map.of(); }
            };
        }
    }

    @Override
    public Flux<String> stream(AgentRequest request) {
        try {
            return textClient.streamChunks(request.getSystemPrompt(), userMessages(request))
                    .map(chunk -> chunk.text())
                    .onErrorResume(e -> Flux.just("Error streaming Deal Desk Workflow Orchestration Agent: " + e.getMessage()));
        } catch (Exception e) {
            return Flux.just("Error streaming Deal Desk Workflow Orchestration Agent: " + e.getMessage());
        }
    }

    private List<String> userMessages(AgentRequest request) {
        List<String> messages = request.getMessages();
        if (messages == null || messages.isEmpty()) {
            return List.of("Orchestrate deal desk workflows and approval processes.");
        }
        return messages;
    }
}
