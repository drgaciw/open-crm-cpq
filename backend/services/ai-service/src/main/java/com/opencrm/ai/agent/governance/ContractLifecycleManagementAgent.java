package com.opencrm.ai.agent.governance;

import com.opencrm.ai.agent.AgentRequest;
import com.opencrm.ai.agent.AgentResponse;
import com.opencrm.ai.agent.CpqAgent;
import com.opencrm.ai.llm.LegacyTextClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

@Service("cpq-agent-030")
public class ContractLifecycleManagementAgent implements CpqAgent {

    private final LegacyTextClient textClient;

    @Autowired
    public ContractLifecycleManagementAgent(LegacyTextClient textClient) {
        this.textClient = textClient;
    }

    @Override
    public String getAgentId() {
        return "cpq-agent-030";
    }

    @Override
    public String getName() {
        return "Contract Lifecycle Management Agent";
    }

    @Override
    public String getDescription() {
        return "Manage contract creation, redlining, and signatures";
    }

    @Override
    public AgentResponse invoke(AgentRequest request) {
        Supplier<String> output = textClient.generateDeferred(request.getSystemPrompt(), userMessages(request));

        return new AgentResponse() {
            @Override
            public boolean isSuccess() {
                return true;
            }

            @Override
            public String getOutput() {
                return output.get();
            }

            @Override
            public Map<String, Object> getMetadata() {
                return Map.of("autonomy", "Automated");
            }
        };
    }

    @Override
    public Flux<String> stream(AgentRequest request) {
        return textClient.stream(request.getSystemPrompt(), userMessages(request))
                .filter(content -> !content.isEmpty());
    }

    private List<String> userMessages(AgentRequest request) {
        return request.getMessages() != null ? request.getMessages() : List.of();
    }
}
