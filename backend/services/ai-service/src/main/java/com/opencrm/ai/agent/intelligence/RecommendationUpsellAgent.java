package com.opencrm.ai.agent.intelligence;

import com.opencrm.ai.agent.AgentRequest;
import com.opencrm.ai.agent.AgentResponse;
import com.opencrm.ai.agent.CpqAgent;
import com.opencrm.ai.llm.LegacyTextClient;
import com.opencrm.ai.profile.SellingProfileContextProvider;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service("cpq-agent-017")
public class RecommendationUpsellAgent implements CpqAgent {

    private final LegacyTextClient textClient;
    private final SellingProfileContextProvider sellingProfiles;

    public RecommendationUpsellAgent(LegacyTextClient textClient,
                                     SellingProfileContextProvider sellingProfiles) {
        this.textClient = textClient;
        this.sellingProfiles = sellingProfiles;
    }

    @Override
    public String getAgentId() {
        return "cpq-agent-017";
    }

    @Override
    public String getName() {
        return "Recommendation & Upsell Agent";
    }

    @Override
    public String getDescription() {
        return "Cross-sell and upsell suggestions based on customer and deal context";
    }

    private List<String> userMessages(AgentRequest request) {
        List<String> messageList = new ArrayList<>();

        if (SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken jwt
                && jwt.isAuthenticated()) {
            String tenant = jwt.getToken().getClaimAsString("tid");
            if (tenant != null && !tenant.isBlank()) {
                String profile = sellingProfiles.promptBlock(tenant);
                if (!profile.isBlank()) {
                    messageList.add(profile);
                }
            }
        }

        if (request.getMessages() != null && !request.getMessages().isEmpty()) {
            messageList.addAll(request.getMessages());
        }
        return messageList;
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
            public Map<String, Object> getMetadata() { return Map.of("autonomy", "Advisory"); }
        };
    }

    @Override
    public Flux<String> stream(AgentRequest request) {
        return textClient.streamChunks(request.getSystemPrompt(), userMessages(request))
                .map(chunk -> chunk.text())
                .filter(content -> !content.isEmpty());
    }
}
