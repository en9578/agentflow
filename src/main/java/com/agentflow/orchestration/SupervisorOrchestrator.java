package com.agentflow.orchestration;

import com.agentflow.core.Agent;
import com.agentflow.core.annotation.OrchestrationMode;
import com.agentflow.core.context.AgentContext;
import com.agentflow.core.exception.AgentNotFoundException;
import com.agentflow.core.message.AgentResponse;
import com.agentflow.core.message.Message;
import com.agentflow.core.message.TokenUsage;
import com.agentflow.orchestration.OrchestrationResult.AgentExecutionRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

public class SupervisorOrchestrator implements Orchestrator {

    private static final Logger log = LoggerFactory.getLogger(SupervisorOrchestrator.class);

    private final Agent supervisor;
    private final List<Agent> workers;
    private final int maxIterations;

    public SupervisorOrchestrator(Agent supervisor, List<Agent> workers, int maxIterations) {
        this.supervisor = supervisor;
        this.workers = workers;
        this.maxIterations = maxIterations;
    }

    @Override
    public OrchestrationMode getMode() { return OrchestrationMode.SUPERVISOR; }

    @Override
    public OrchestrationResult orchestrate(OrchestrationContext context) {
        AgentContext supervisorCtx = context.getAgentContext(supervisor.getMetadata().name());
        List<AgentExecutionRecord> records = new ArrayList<>();
        Message task = context.getInitialMessage();

        for (int iteration = 0; iteration < maxIterations; iteration++) {
            context.checkCancelled();

            String supervisorPrompt = buildSupervisorPrompt(task, records, workers, iteration);
            AgentResponse supervisorDecision = supervisor.receive(
                supervisorCtx, Message.user(supervisorPrompt));

            if (supervisorDecision.isFinal() ||
                "FINISH".equals(supervisorDecision.getMetadata("action"))) {
                records.add(createRecord(supervisor, iteration,
                    Message.user(supervisorPrompt), supervisorDecision));
                return OrchestrationResult.completed(context.getOrchestrationId(),
                    records, aggregateTokenUsage(records), supervisorDecision.getContent());
            }

            String assignedWorkerName = supervisorDecision.getMetadata("assignee");
            String subtask = supervisorDecision.getMetadata("subtask");

            if (assignedWorkerName == null || subtask == null) {
                log.warn("Supervisor returned invalid delegation: assignee={}, subtask={}",
                    assignedWorkerName, subtask);
                continue;
            }

            Agent worker = findWorker(assignedWorkerName);
            AgentContext workerCtx = context.getAgentContext(worker.getMetadata().name());
            AgentResponse workerResult = worker.receive(workerCtx, Message.user(subtask));

            records.add(createRecord(worker, iteration, Message.user(subtask), workerResult));

            task = Message.user(String.format(
                "## Task Status Update\nWorker: %s\nSubtask: %s\nResult: %s\n\n" +
                "## Remaining\nPlease review the result and decide the next action.",
                assignedWorkerName, subtask, workerResult.getContent()));
        }

        AgentResponse finalResponse = supervisor.receive(supervisorCtx,
            Message.user("TIME LIMIT REACHED. Please provide your final answer now:\n" + task.getContent()));
        records.add(createRecord(supervisor, maxIterations, task, finalResponse));
        return OrchestrationResult.completed(context.getOrchestrationId(),
            records, aggregateTokenUsage(records), finalResponse.getContent());
    }

    private Agent findWorker(String name) {
        return workers.stream()
            .filter(w -> w.getMetadata().name().equals(name))
            .findFirst()
            .orElseThrow(() -> new AgentNotFoundException(
                "Worker not found in supervisor's team: " + name));
    }

    private String buildSupervisorPrompt(Message task, List<AgentExecutionRecord> history,
                                           List<Agent> workers, int currentIteration) {
        StringBuilder sb = new StringBuilder();
        sb.append("## Role\nYou are a Supervisor Agent responsible for coordinating a team.\n\n");
        sb.append("## Original Task\n").append(task.getContent()).append("\n\n");
        sb.append("## Your Team\n");
        for (Agent worker : workers) {
            sb.append("- **").append(worker.getMetadata().name()).append("**: ")
              .append(worker.getMetadata().description()).append("\n");
        }
        if (!history.isEmpty()) {
            sb.append("\n## Work Completed So Far\n");
            for (AgentExecutionRecord record : history) {
                sb.append("### ").append(record.agentName()).append("\n");
                sb.append("Result: ").append(record.output().getContent()).append("\n\n");
            }
        }
        sb.append(String.format("\n## Instructions\n- Current iteration: %d/%d\n" +
            "- Respond with JSON: {\"action\": \"DELEGATE\"|\"FINISH\", " +
            "\"assignee\": \"worker_name\", \"subtask\": \"description\", \"reason\": \"...\"}\n",
            currentIteration + 1, maxIterations));
        return sb.toString();
    }

    private AgentExecutionRecord createRecord(Agent agent, int iteration,
                                                Message input, AgentResponse output) {
        return new AgentExecutionRecord(
            agent.getMetadata().name(), agent.getMetadata().role(), iteration,
            input, output, output.getDurationMillis(), Instant.now(), Instant.now()
        );
    }

    private TokenUsage aggregateTokenUsage(List<AgentExecutionRecord> records) {
        return records.stream()
            .map(r -> r.output().getTokenUsage())
            .filter(java.util.Objects::nonNull)
            .reduce(TokenUsage::merge)
            .orElse(TokenUsage.empty());
    }
}
