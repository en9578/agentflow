package com.agentflow.orchestration;

import com.agentflow.core.Agent;
import com.agentflow.core.annotation.OrchestrationMode;
import com.agentflow.core.context.AgentContext;
import com.agentflow.core.exception.OrchestrationException;
import com.agentflow.core.message.AgentResponse;
import com.agentflow.core.message.Message;
import com.agentflow.core.message.TokenUsage;
import com.agentflow.orchestration.OrchestrationResult.AgentExecutionRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class RouterOrchestrator implements Orchestrator {

    private static final Logger log = LoggerFactory.getLogger(RouterOrchestrator.class);

    private final Agent router;
    private final Map<String, Agent> routeTable;

    public RouterOrchestrator(Agent router, Map<String, Agent> routeTable) {
        this.router = router;
        this.routeTable = routeTable;
    }

    @Override
    public OrchestrationMode getMode() { return OrchestrationMode.ROUTER; }

    @Override
    public OrchestrationResult orchestrate(OrchestrationContext context) {
        List<AgentExecutionRecord> records = new ArrayList<>();
        Message currentMessage = context.getInitialMessage();

        AgentResponse routingDecision = router.receive(
            context.getAgentContext(router.getMetadata().name()), currentMessage);

        String targetAgent = routingDecision.getMetadata("target");
        if (targetAgent == null) {
            targetAgent = routingDecision.getContent();
        }

        Agent target = routeTable.get(targetAgent);
        if (target == null) {
            return OrchestrationResult.failed(context.getOrchestrationId(),
                records, TokenUsage.empty(), "Agent not found in route table: " + targetAgent);
        }

        AgentContext agentCtx = context.getAgentContext(target.getMetadata().name());
        AgentResponse response = target.receive(agentCtx, currentMessage);

        records.add(new AgentExecutionRecord(
            target.getMetadata().name(), target.getMetadata().role(), 0,
            currentMessage, response, response.getDurationMillis(),
            Instant.now(), Instant.now()
        ));

        TokenUsage totalUsage = response.getTokenUsage() != null ?
            response.getTokenUsage() : TokenUsage.empty();

        return OrchestrationResult.completed(context.getOrchestrationId(),
            records, totalUsage, response.getContent());
    }
}
