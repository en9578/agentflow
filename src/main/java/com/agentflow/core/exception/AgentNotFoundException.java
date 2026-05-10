package com.agentflow.core.exception;

public class AgentNotFoundException extends AgentFlowException {
    public AgentNotFoundException(String name) { super("Agent not found: " + name); }
}
