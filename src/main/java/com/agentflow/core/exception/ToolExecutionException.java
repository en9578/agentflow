package com.agentflow.core.exception;

public class ToolExecutionException extends AgentFlowException {
    public ToolExecutionException(String message) { super(message); }
    public ToolExecutionException(String message, Throwable cause) { super(message, cause); }
}
