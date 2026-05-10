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
import java.util.concurrent.*;

public class MapReduceOrchestrator implements Orchestrator {

    private static final Logger log = LoggerFactory.getLogger(MapReduceOrchestrator.class);

    private final List<Agent> workers;
    private final Agent reducer;
    private final ExecutorService executorService;

    public MapReduceOrchestrator(List<Agent> workers, Agent reducer) {
        this.workers = workers;
        this.reducer = reducer;
        this.executorService = Executors.newCachedThreadPool();
    }

    @Override
    public OrchestrationMode getMode() { return OrchestrationMode.MAP_REDUCE; }

    @Override
    public OrchestrationResult orchestrate(OrchestrationContext context) {
        Message task = context.getInitialMessage();

        List<CompletableFuture<AgentExecutionRecord>> mapFutures = workers.stream()
            .map(worker -> CompletableFuture.supplyAsync(() -> {
                context.checkCancelled();
                AgentContext workerCtx = context.getAgentContext(worker.getMetadata().name());
                long start = System.currentTimeMillis();
                try {
                    AgentResponse response = worker.receive(workerCtx, task);
                    return new AgentExecutionRecord(
                        worker.getMetadata().name(), AgentRole.WORKER, 0,
                        task, response, System.currentTimeMillis() - start,
                        Instant.ofEpochMilli(start), Instant.now()
                    );
                } catch (Exception e) {
                    return new AgentExecutionRecord(
                        worker.getMetadata().name(), AgentRole.WORKER, 0,
                        task, AgentResponse.error(e.getMessage()),
                        System.currentTimeMillis() - start,
                        Instant.ofEpochMilli(start), Instant.now()
                    );
                }
            }, executorService))
            .toList();

        List<AgentExecutionRecord> mapRecords;
        try {
            CompletableFuture.allOf(mapFutures.toArray(new CompletableFuture[0]))
                .get(300, TimeUnit.SECONDS);
            mapRecords = mapFutures.stream().map(CompletableFuture::join).toList();
        } catch (Exception e) {
            mapFutures.forEach(f -> f.cancel(true));
            mapRecords = mapFutures.stream()
                .filter(CompletableFuture::isDone)
                .map(CompletableFuture::join).toList();
        }

        StringBuilder sb = new StringBuilder();
        sb.append("## Original Task\n").append(task.getContent()).append("\n\n");
        sb.append("## Worker Results\n");
        for (int i = 0; i < mapRecords.size(); i++) {
            AgentExecutionRecord record = mapRecords.get(i);
            sb.append("### Result ").append(i + 1).append(" from ").append(record.agentName()).append("\n");
            sb.append(record.output().getContent()).append("\n\n");
        }
        sb.append("## Instructions\nPlease synthesize the following results:");
        Message reduceInput = Message.user(sb.toString());

        AgentContext reducerCtx = context.getAgentContext(reducer.getMetadata().name());
        AgentResponse reduceResponse = reducer.receive(reducerCtx, reduceInput);

        List<AgentExecutionRecord> allRecords = new ArrayList<>(mapRecords);
        allRecords.add(new AgentExecutionRecord(
            reducer.getMetadata().name(), AgentRole.WORKER, mapRecords.size(),
            reduceInput, reduceResponse, reduceResponse.getDurationMillis(),
            Instant.now(), Instant.now()
        ));

        TokenUsage totalUsage = allRecords.stream()
            .map(r -> r.output().getTokenUsage())
            .filter(java.util.Objects::nonNull)
            .reduce(TokenUsage::merge)
            .orElse(TokenUsage.empty());

        return OrchestrationResult.completed(context.getOrchestrationId(),
            allRecords, totalUsage, reduceResponse.getContent());
    }
}
