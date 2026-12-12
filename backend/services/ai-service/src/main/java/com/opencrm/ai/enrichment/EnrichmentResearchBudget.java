package com.opencrm.ai.enrichment;

/**
 * Per-task research budget for DRG-513 enrichment.
 *
 * <p>Caps outbound web fetches, LLM calls, and total fetched characters per task. Once any cap is
 * reached, callers must stop immediately and record {@link #exhaustedReason()}.
 */
public final class EnrichmentResearchBudget {

    private final int maxFetches;
    private final int maxLlmCalls;
    private final int maxTotalChars;

    private int fetchesUsed;
    private int llmCallsUsed;
    private int charsConsumed;
    private String exhaustedReason;

    public EnrichmentResearchBudget(int maxFetches, int maxLlmCalls, int maxTotalChars) {
        if (maxFetches < 0 || maxLlmCalls < 0 || maxTotalChars < 0) {
            throw new IllegalArgumentException("Budget limits must not be negative");
        }
        this.maxFetches = maxFetches;
        this.maxLlmCalls = maxLlmCalls;
        this.maxTotalChars = maxTotalChars;
    }

    public static EnrichmentResearchBudget from(EnrichmentProperties properties, Integer taskFetchBudgetOverride) {
        int fetches = properties.getMaxFetches();
        if (taskFetchBudgetOverride != null && taskFetchBudgetOverride >= 0) {
            fetches = Math.min(fetches, taskFetchBudgetOverride);
        }
        return new EnrichmentResearchBudget(fetches, properties.getMaxLlmCalls(), properties.getMaxTotalChars());
    }

    public boolean tryConsumeFetch() {
        if (fetchesUsed >= maxFetches) {
            markExhausted("Fetch budget exhausted (" + fetchesUsed + "/" + maxFetches + ")");
            return false;
        }
        fetchesUsed++;
        return true;
    }

    public boolean tryConsumeLlmCall() {
        if (llmCallsUsed >= maxLlmCalls) {
            markExhausted("LLM call budget exhausted (" + llmCallsUsed + "/" + maxLlmCalls + ")");
            return false;
        }
        llmCallsUsed++;
        return true;
    }

    /**
     * Attempts to consume {@code chars} characters of fetched content. Returns the number of
     * characters admitted (0 if already exhausted, or a truncated remainder when exceeding the cap).
     */
    public int consumeChars(int requestedChars) {
        if (requestedChars <= 0) {
            return 0;
        }
        int remaining = maxTotalChars - charsConsumed;
        if (remaining <= 0) {
            markExhausted("Character budget exhausted (" + charsConsumed + "/" + maxTotalChars + ")");
            return 0;
        }
        if (requestedChars > remaining) {
            charsConsumed = maxTotalChars;
            markExhausted("Character budget exhausted (" + charsConsumed + "/" + maxTotalChars + ")");
            return remaining;
        }
        charsConsumed += requestedChars;
        return requestedChars;
    }

    public boolean isExhausted() {
        return exhaustedReason != null;
    }

    public String exhaustedReason() {
        return exhaustedReason;
    }

    public int fetchesUsed() {
        return fetchesUsed;
    }

    public int llmCallsUsed() {
        return llmCallsUsed;
    }

    public int charsConsumed() {
        return charsConsumed;
    }

    public int maxFetches() {
        return maxFetches;
    }

    public int maxLlmCalls() {
        return maxLlmCalls;
    }

    public int maxTotalChars() {
        return maxTotalChars;
    }

    private void markExhausted(String reason) {
        if (this.exhaustedReason == null) {
            this.exhaustedReason = reason;
        }
    }
}
