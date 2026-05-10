package com.agentflow.core;

import com.agentflow.core.annotation.AgentRole;
import com.agentflow.core.annotation.ReasoningMode;

import java.util.Set;

public record AgentMetadata(
    String name,
    String description,
    ReasoningMode reasoningMode,
    String model,
    Set<String> tags,
    AgentRole role,
    int order,
    int maxConcurrency,
    long timeoutMillis,
    Class<?> agentClass
) {
    public static AgentMetadata fromAnnotation(com.agentflow.core.annotation.Agent annotation, Class<?> clazz) {
        return new AgentMetadata(
            annotation.name(),
            annotation.description(),
            annotation.reasoningMode(),
            annotation.model(),
            Set.of(annotation.tags()),
            annotation.role(),
            annotation.order(),
            annotation.maxConcurrency(),
            annotation.timeoutMillis(),
            clazz
        );
    }
}
