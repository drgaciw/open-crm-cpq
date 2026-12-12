package com.opencrm.ai.enrichment;

import com.opencrm.ai.task.AgentTask;
import com.opencrm.ai.task.AgentTaskHandler;
import org.springframework.stereotype.Component;

/**
 * Durable work-queue handler for {@code enrichment.organization} tasks (ADR-029 / DRG-513).
 */
@Component
public class OrganizationEnrichmentTaskHandler implements AgentTaskHandler {

    private final EnrichmentAgentService enrichmentService;

    public OrganizationEnrichmentTaskHandler(EnrichmentAgentService enrichmentService) {
        this.enrichmentService = enrichmentService;
    }

    @Override
    public String kind() {
        return EnrichmentModels.ORGANIZATION_TASK_KIND;
    }

    @Override
    public void handle(AgentTask task) {
        enrichmentService.enrich(task);
    }
}
