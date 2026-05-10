package com.agentflow.reasoning;

import com.agentflow.core.message.TokenUsage;
import com.agentflow.core.message.ToolCall;
import com.agentflow.core.message.ToolResult;

import java.time.Instant;
import java.util.List;

public class ReasoningResult {

    private final boolean success;
    private final String finalAnswer;
    private final String errorMessage;
    private final List<ReasoningStep> steps;
    private final TokenUsage totalTokenUsage;
    private final long durationMillis;
    private final int totalIterations;

    public ReasoningResult(boolean success, String finalAnswer, String errorMessage,
                            List<ReasoningStep> steps, TokenUsage totalTokenUsage,
                            int totalIterations, long durationMillis) {
        this.success = success;
        this.finalAnswer = finalAnswer;
        this.errorMessage = errorMessage;
        this.steps = steps != null ? List.copyOf(steps) : List.of();
        this.totalTokenUsage = totalTokenUsage;
        this.totalIterations = totalIterations;
        this.durationMillis = durationMillis;
    }

    public static ReasoningResult success(List<ReasoningStep> steps, String finalAnswer,
                                           TokenUsage usage, int iterations, long durationMs) {
        return new ReasoningResult(true, finalAnswer, null, steps, usage, iterations, durationMs);
    }

    public static ReasoningResult error(String message, List<ReasoningStep> steps) {
        return new ReasoningResult(false, null, message, steps, null, 0, 0);
    }

    public String getTrace() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < steps.size(); i++) {
            ReasoningStep step = steps.get(i);
            sb.append(String.format("[Step %d] %s: %s\n", i + 1, step.type(), step.content()));
        }
        return sb.toString();
    }

    public boolean isSuccess() { return success; }
    public String getFinalAnswer() { return finalAnswer; }
    public String getErrorMessage() { return errorMessage; }
    public List<ReasoningStep> getSteps() { return steps; }
    public TokenUsage getTotalTokenUsage() { return totalTokenUsage; }
    public long getDurationMillis() { return durationMillis; }
    public int getTotalIterations() { return totalIterations; }
}
