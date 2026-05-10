package com.agentflow.orchestration;

import com.agentflow.core.Agent;
import com.agentflow.core.annotation.OrchestrationMode;
import com.agentflow.core.context.AgentContext;
import com.agentflow.core.message.AgentResponse;
import com.agentflow.core.message.Message;
import com.agentflow.core.message.TokenUsage;
import com.agentflow.memory.Blackboard;
import com.agentflow.orchestration.OrchestrationResult.AgentExecutionRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

public class CollaborativeOrchestrator implements Orchestrator {

    private static final Logger log = LoggerFactory.getLogger(CollaborativeOrchestrator.class);

    private final List<Agent> participants;
    private final Blackboard blackboard;
    private final int maxRounds;

    public CollaborativeOrchestrator(List<Agent> participants, Blackboard blackboard, int maxRounds) {
        this.participants = participants;
        this.blackboard = blackboard;
        this.maxRounds = maxRounds;
    }

    @Override
    public OrchestrationMode getMode() { return OrchestrationMode.COLLABORATIVE; }

    @Override
    public OrchestrationResult orchestrate(OrchestrationContext context) {
        if (blackboard != null) {
            blackboard.post(context.getInitialMessage());
        }
        List<AgentExecutionRecord> records = new ArrayList<>();

        for (int round = 0; round < maxRounds; round++) {
            context.checkCancelled();

            for (Agent agent : participants) {
                AgentContext agentCtx = context.getAgentContext(agent.getMetadata().name());

                String roundPrompt = buildRoundPrompt(agent, round);
                AgentResponse response = agent.receive(agentCtx, Message.user(roundPrompt));

                if (blackboard != null) {
                    blackboard.post(Message.assistant(response.getContent(), null));
                }

                records.add(new AgentExecutionRecord(
                    agent.getMetadata().name(), agent.getMetadata().role(), round,
                    Message.user(roundPrompt), response, response.getDurationMillis(),
                    Instant.now(), Instant.now()
                ));

                if (response.isFinal()) {
                    return OrchestrationResult.completed(context.getOrchestrationId(),
                        records, aggregateTokenUsage(records), response.getContent());
                }
            }
        }

        String summary = summarizeDiscussion(records);
        return OrchestrationResult.completed(context.getOrchestrationId(),
            records, aggregateTokenUsage(records), summary);
    }

    private String buildRoundPrompt(Agent agent, int round) {
        StringBuilder sb = new StringBuilder();
        sb.append("## Round ").append(round + 1).append(" Discussion\n\n");
        if (blackboard != null) {
            List<Message> discussion = blackboard.read(agent.getMetadata().name());
            sb.append("### Recent Discussion\n");
            for (Message msg : discussion) {
                sb.append("[").append(msg.getRole()).append("]: ")
                  .append(msg.getContent()).append("\n\n");
            }
        }
        sb.append(String.format("### Your Turn\nYou are **%s** (%s).\n" +
            "Based on the discussion above, provide your perspective.\n" +
            "If you think a consensus is reached, state your final conclusion.\n",
            agent.getMetadata().name(), agent.getMetadata().description()));
        return sb.toString();
    }

    private String summarizeDiscussion(List<AgentExecutionRecord> records) {
        StringBuilder sb = new StringBuilder("## Discussion Summary\n\n");
        for (AgentExecutionRecord record : records) {
            sb.append("**").append(record.agentName()).append("**: ")
              .append(record.output().getContent()).append("\n\n");
        }
        return sb.toString();
    }

    private TokenUsage aggregateTokenUsage(List<AgentExecutionRecord> records) {
        return records.stream()
            .map(r -> r.output().getTokenUsage())
            .filter(java.util.Objects::nonNull)
            .reduce(TokenUsage::merge)
            .orElse(TokenUsage.empty());
    }
}
