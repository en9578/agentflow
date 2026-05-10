package com.agentflow.core.exception;

public class AgentExecutionException extends AgentFlowException {
    public AgentExecutionException(String message) { super(message); }
    public AgentExecutionException(String message, Throwable cause) { super(message, cause); }
}
