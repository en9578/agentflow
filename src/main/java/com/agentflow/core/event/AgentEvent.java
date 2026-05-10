package com.agentflow.core.event;

import com.agentflow.core.message.AgentResponse;
import org.springframework.context.ApplicationEvent;

import java.time.Instant;
import java.util.Map;

public class AgentEvent extends ApplicationEvent {

    public enum EventType {
        AGENT_STARTED, AGENT_COMPLETED, AGENT_FAILED, AGENT_TIMEOUT,
        TOOL_CALL_STARTED, TOOL_CALL_COMPLETED, TOOL_CALL_FAILED,
        ORCHESTRATION_STARTED, ORCHESTRATION_COMPLETED, ORCHESTRATION_FAILED
    }

    private final EventType type;
    private final String agentId;
    private final String sessionId;
    private final String agentName;
    private final Map<String, Object> payload;
    private final Instant eventTimestamp;

    public AgentEvent(EventType type, String agentId, String sessionId,
                       String agentName, Map<String, Object> payload, Instant eventTimestamp) {
        super(agentName);
        this.type = type;
        this.agentId = agentId;
        this.sessionId = sessionId;
        this.agentName = agentName;
        this.payload = payload;
        this.eventTimestamp = eventTimestamp;
    }

    public static AgentEvent completed(String agentId, String sessionId,
                                        String name, long durationMs, AgentResponse response) {
        return new AgentEvent(EventType.AGENT_COMPLETED, agentId, sessionId, name,
            Map.of("durationMs", durationMs, "response", response), Instant.now());
    }

    public static AgentEvent failed(String agentId, String sessionId,
                                     String name, Exception error) {
        return new AgentEvent(EventType.AGENT_FAILED, agentId, sessionId, name,
            Map.of("error", error.getMessage()), Instant.now());
    }

    public EventType getType() { return type; }
    public String getAgentId() { return agentId; }
    public String getSessionId() { return sessionId; }
    public String getAgentName() { return agentName; }
    public Map<String, Object> getPayload() { return payload; }
    public Instant getEventTimestamp() { return eventTimestamp; }
}
