package com.agentflow.orchestration;

import com.agentflow.core.Agent;
import com.agentflow.core.annotation.AgentRole;
import com.agentflow.core.annotation.OrchestrationMode;
import com.agentflow.core.context.AgentContext;
import com.agentflow.core.message.AgentResponse;
import com.agentflow.core.message.Message;
import com.agentflow.core.message.TokenUsage;
import com.agentflow.orchestration.OrchestrationResult.AgentExecutionRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

public class PipelineOrchestrator implements Orchestrator {

    private static final Logger log = LoggerFactory.getLogger(PipelineOrchestrator.class);

    private final List<Agent> pipeline;
    private volatile OrchestrationStatus status = OrchestrationStatus.IDLE;

    public PipelineOrchestrator(List<Agent> pipeline) {
        this.pipeline = pipeline;
    }

    @Override
    public OrchestrationMode getMode() { return OrchestrationMode.PIPELINE; }

    @Override
    public OrchestrationResult orchestrate(OrchestrationContext context) {
        status = OrchestrationStatus.RUNNING;
        List<AgentExecutionRecord> records = new ArrayList<>();
        Message currentMessage = context.getInitialMessage();
        TokenUsage totalUsage = TokenUsage.empty();

        for (int i = 0; i < pipeline.size(); i++) {
            context.checkCancelled();
            Agent agent = pipeline.get(i);
            AgentContext agentCtx = context.getAgentContext(agent.getMetadata().name());

            Instant start = Instant.now();
            AgentResponse response = agent.receive(agentCtx, currentMessage);
            Instant end = Instant.now();

            records.add(new AgentExecutionRecord(
                agent.getMetadata().name(), agent.getMetadata().role(), i,
                currentMessage, response,
                java.time.Duration.between(start, end).toMillis(), start, end
            ));

            if (response.getTokenUsage() != null) {
                totalUsage = totalUsage.merge(response.getTokenUsage());
            }

            if (response.getStatus() == AgentResponse.Status.ERROR) {
                status = OrchestrationStatus.FAILED;
                return OrchestrationResult.failed(context.getOrchestrationId(),
                    records, totalUsage, "Agent failed: " + agent.getMetadata().name());
            }

            currentMessage = Message.user(response.getContent());
        }

        status = OrchestrationStatus.COMPLETED;
        return OrchestrationResult.completed(context.getOrchestrationId(),
            records, totalUsage, currentMessage.getContent());
    }

    @Override
    public OrchestrationStatus getStatus() { return status; }
}
