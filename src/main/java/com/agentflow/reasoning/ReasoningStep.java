package com.agentflow.reasoning;

import com.agentflow.core.message.TokenUsage;
import com.agentflow.core.message.ToolCall;
import com.agentflow.core.message.ToolResult;

import java.time.Instant;
import java.util.List;

public record ReasoningStep(
    StepType type,
    String content,
    List<ToolCall> toolCalls,
    List<ToolResult> toolResults,
    TokenUsage tokenUsage,
    Instant timestamp
) {
    public enum StepType {
        THOUGHT, ACTION, OBSERVATION, FINAL
    }

    public static ReasoningStep thought(String content) {
        return new ReasoningStep(StepType.THOUGHT, content, List.of(), List.of(), null, Instant.now());
    }

    public static ReasoningStep action(List<ToolCall> calls) {
        return new ReasoningStep(StepType.ACTION, null, calls, List.of(), null, Instant.now());
    }

    public static ReasoningStep observation(List<ToolResult> results) {
        return new ReasoningStep(StepType.OBSERVATION, null, List.of(), results, null, Instant.now());
    }

    public static ReasoningStep finalAnswer(String answer, TokenUsage usage) {
        return new ReasoningStep(StepType.FINAL, answer, List.of(), List.of(), usage, Instant.now());
    }
}