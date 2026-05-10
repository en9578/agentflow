package com.agentflow.core.exception;

public class OrchestrationException extends AgentFlowException {
    public OrchestrationException(String message) { super(message); }
    public OrchestrationException(String message, Throwable cause) { super(message, cause); }
}
