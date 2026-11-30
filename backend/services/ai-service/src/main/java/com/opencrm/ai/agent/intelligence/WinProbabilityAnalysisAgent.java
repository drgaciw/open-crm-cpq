package com.opencrm.ai.agent.intelligence;

import com.opencrm.ai.agent.AgentRequest;
import com.opencrm.ai.agent.AgentResponse;
import com.opencrm.ai.agent.CpqAgent;
import com.opencrm.ai.llm.LegacyTextClient;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Map;

@Service("cpq-agent-026")
public class WinProbabilityAnalysisAgent implements CpqAgent {

    private final LegacyTextClient textClient;

    public WinProbabilityAnalysisAgent(LegacyTextClient textClient) {
        this.textClient = textClient;
    }

    @Override
    public String getAgentId() {
        return "cpq-agent-026";
    }

    @Override
    public String getName() {
        return "Win Probability Analysis Agent";
    }

    @Override
    public String getDescription() {
        return "Analyze and predict win probability for deals and quotes";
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
            String errorMsg = "Error invoking Win Probability Analysis Agent: " + e.getMessage();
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
                    .onErrorResume(e -> Flux.just("Error streaming Win Probability Analysis Agent: " + e.getMessage()));
        } catch (Exception e) {
            return Flux.just("Error streaming Win Probability Analysis Agent: " + e.getMessage());
        }
    }

    private List<String> userMessages(AgentRequest request) {
        List<String> messages = request.getMessages();
        if (messages == null || messages.isEmpty()) {
            return List.of("Analyze the win probability for the provided deal or quote.");
        }
        return messages;
    }
}
