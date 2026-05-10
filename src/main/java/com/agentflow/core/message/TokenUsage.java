package com.agentflow.core.message;

import java.math.BigDecimal;

public class TokenUsage {

    private final long inputTokens;
    private final long outputTokens;
    private final long totalTokens;
    private final long cacheHitTokens;
    private final long cacheCreationTokens;

    public TokenUsage(long inputTokens, long outputTokens, long totalTokens,
                       long cacheHitTokens, long cacheCreationTokens) {
        this.inputTokens = inputTokens;
        this.outputTokens = outputTokens;
        this.totalTokens = totalTokens;
        this.cacheHitTokens = cacheHitTokens;
        this.cacheCreationTokens = cacheCreationTokens;
    }

    public static TokenUsage empty() {
        return new TokenUsage(0, 0, 0, 0, 0);
    }

    public TokenUsage merge(TokenUsage other) {
        if (other == null) return this;
        return new TokenUsage(
            this.inputTokens + other.inputTokens,
            this.outputTokens + other.outputTokens,
            this.totalTokens + other.totalTokens,
            this.cacheHitTokens + other.cacheHitTokens,
            this.cacheCreationTokens + other.cacheCreationTokens
        );
    }

    public BigDecimal estimateCost(BigDecimal inputPrice, BigDecimal outputPrice) {
        return inputPrice.multiply(BigDecimal.valueOf(inputTokens / 1000.0))
            .add(outputPrice.multiply(BigDecimal.valueOf(outputTokens / 1000.0)));
    }

    public long getInputTokens() { return inputTokens; }
    public long getOutputTokens() { return outputTokens; }
    public long getTotalTokens() { return totalTokens; }
    public long getCacheHitTokens() { return cacheHitTokens; }
    public long getCacheCreationTokens() { return cacheCreationTokens; }
}
