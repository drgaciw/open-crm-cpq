package com.opencrm.ai.agent.subscription;

import com.opencrm.ai.agent.AgentRequest;
import com.opencrm.ai.agent.AgentResponse;
import com.opencrm.ai.agent.CpqAgent;
import com.opencrm.ai.llm.LegacyTextClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Map;
import java.util.HashMap;

@Service("cpq-agent-022")
public class PerpetualLicenseAgent implements CpqAgent {

    private final LegacyTextClient textClient;

    @Autowired
    public PerpetualLicenseAgent(LegacyTextClient textClient) {
        this.textClient = textClient;
    }

    @Override
    public String getAgentId() {
        return "cpq-agent-022";
    }

    @Override
    public String getName() {
        return "Perpetual License Agent";
    }

    @Override
    public String getDescription() {
        return "On-prem one-time license pricing and core pack rounding";
    }

    private List<String> userMessages(AgentRequest request) {
        return request.getMessages() != null ? request.getMessages() : List.of();
    }

    @Override
    public AgentResponse invoke(AgentRequest request) {
        try {
            final String finalOutput = textClient.generateOrEmpty(request.getSystemPrompt(), userMessages(request));

            return new AgentResponse() {
                @Override
                public boolean isSuccess() { return true; }
                @Override
                public String getOutput() { return finalOutput; }
                @Override
                public Map<String, Object> getMetadata() {
                    Map<String, Object> metadata = new HashMap<>();
                    metadata.put("autonomy", "Automated");
                    metadata.put("agentId", getAgentId());
                    metadata.put("agentName", getName());
                    return metadata;
                }
            };
        } catch (Exception e) {
            return new AgentResponse() {
                @Override
                public boolean isSuccess() { return false; }
                @Override
                public String getOutput() { return "Error executing LLM call: " + e.getMessage(); }
                @Override
                public Map<String, Object> getMetadata() {
                    Map<String, Object> metadata = new HashMap<>();
                    metadata.put("autonomy", "Automated");
                    metadata.put("error", e.getMessage());
                    return metadata;
                }
            };
        }
    }

    @Override
    public Flux<String> stream(AgentRequest request) {
        try {
            return textClient.streamChunks(request.getSystemPrompt(), userMessages(request))
                .map(chunk -> chunk.text())
                .filter(content -> !content.isEmpty());
        } catch (Exception e) {
            return Flux.error(e);
        }
    }
}
