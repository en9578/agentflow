package com.agentflow.core.annotation;

public enum ToolErrorStrategy {
    THROW,
    RETURN_ERROR,
    RETRY,
    SKIP
}
