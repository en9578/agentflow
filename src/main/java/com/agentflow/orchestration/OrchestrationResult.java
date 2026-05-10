package com.agentflow.orchestration;

import com.agentflow.core.annotation.AgentRole;
import com.agentflow.core.message.AgentResponse;
import com.agentflow.core.message.Message;
import com.agentflow.core.message.TokenUsage;

import java.time.Instant;
import java.util.*;

public class OrchestrationResult {

    private final String orchestrationId;
    private final OrchestrationStatus status;
    private final String finalOutput;
    private final List<AgentExecutionRecord> executionRecords;
    private final TokenUsage totalTokenUsage;
    private final long durationMillis;
    private final Map<String, Object> metadata;

    public OrchestrationResult(String orchestrationId, OrchestrationStatus status,
                                String finalOutput, List<AgentExecutionRecord> executionRecords,
                                TokenUsage totalTokenUsage, long durationMillis,
                                Map<String, Object> metadata) {
        this.orchestrationId = orchestrationId;
        this.status = status;
        this.finalOutput = finalOutput;
        this.executionRecords = executionRecords != null ? List.copyOf(executionRecords) : List.of();
        this.totalTokenUsage = totalTokenUsage;
        this.durationMillis = durationMillis;
        this.metadata = metadata != null ? Map.copyOf(metadata) : Map.of();
    }

    public static OrchestrationResult completed(String id, List<AgentExecutionRecord> records,
                                                 TokenUsage usage, String output) {
        return new OrchestrationResult(id, OrchestrationStatus.COMPLETED, output,
            records, usage, 0, Map.of());
    }

    public static OrchestrationResult failed(String id, List<AgentExecutionRecord> records,
                                              TokenUsage usage, String error) {
        return new OrchestrationResult(id, OrchestrationStatus.FAILED, error,
            records, usage, 0, Map.of("error", error));
    }

    public Optional<AgentResponse> getAgentResult(String agentName) {
        return executionRecords.stream()
            .filter(r -> r.agentName().equals(agentName))
            .map(AgentExecutionRecord::output)
            .findFirst();
    }

    public String getOrchestrationId() { return orchestrationId; }
    public OrchestrationStatus getStatus() { return status; }
    public String getFinalOutput() { return finalOutput; }
    public List<AgentExecutionRecord> getExecutionRecords() { return executionRecords; }
    public TokenUsage getTotalTokenUsage() { return totalTokenUsage; }
    public long getDurationMillis() { return durationMillis; }
    public Map<String, Object> getMetadata() { return metadata; }

    public record AgentExecutionRecord(
        String agentName,
        AgentRole role,
        int executionOrder,
        Message input,
        AgentResponse output,
        long durationMillis,
        Instant startTime,
        Instant endTime
    ) {}
}
