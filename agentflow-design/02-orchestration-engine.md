# AgentFlow 编排引擎详细设计

> **模块**: `com.agentflow.orchestration` — 5种编排模式的完整设计

---

## 1. 编排引擎架构

```
┌─────────────────────────────────────────────────────────────┐
│                    Orchestration Engine                      │
├─────────────────────────────────────────────────────────────┤
│                                                             │
│  ┌─────────────────────────────────────────────────────┐    │
│  │              OrchestratorFactory                     │    │
│  │  Orchestrator create(OrchestrationConfig config)     │    │
│  │  Orchestrator create(OrchestrationDefinition def)    │    │
│  └─────────────────────┬───────────────────────────────┘    │
│                        │                                     │
│         ┌──────────────┼──────────────┬──────────────┐      │
│         ▼              ▼              ▼              ▼      │
│  ┌────────────┐ ┌────────────┐ ┌────────────┐ ┌─────────┐  │
│  │  Pipeline  │ │ MapReduce  │ │   Router   │ │Supervisor│  │
│  │Orchestrator│ │Orchestrator│ │Orchestrator│ │Orchestr. │  │
│  └────────────┘ └────────────┘ └────────────┘ └─────────┘  │
│                                                             │
│  ┌─────────────────────────────────────────────────────┐    │
│  │          CollaborativeOrchestrator                   │    │
│  │          (基于Blackboard的多Agent对话)               │    │
│  └─────────────────────────────────────────────────────┘    │
│                                                             │
│  ┌─────────────────────────────────────────────────────┐    │
│  │                 Orchestration SPI                    │    │
│  │        (开发者可实现自定义Orchestrator)              │    │
│  └─────────────────────────────────────────────────────┘    │
│                                                             │
└─────────────────────────────────────────────────────────────┘
```

---

## 2. 编排器核心接口

### 2.1 `Orchestrator`

```java
package com.agentflow.orchestration;

public interface Orchestrator {

    /** 获取编排模式 */
    OrchestrationMode getMode();

    /** 执行编排 */
    OrchestrationResult orchestrate(OrchestrationContext context);

    /** 取消执行 */
    default void cancel() {
        throw new UnsupportedOperationException("Cancel not supported");
    }

    /** 获取执行状态 */
    default OrchestrationStatus getStatus() {
        return OrchestrationStatus.IDLE;
    }
}

public enum OrchestrationStatus {
    IDLE, RUNNING, COMPLETED, FAILED, CANCELLED, TIMEOUT
}
```

### 2.2 `OrchestrationContext`

```java
package com.agentflow.orchestration;

public class OrchestrationContext {

    private final String orchestrationId;
    private final OrchestrationMode mode;
    private final Message initialMessage;
    private final Map<String, Object> parameters;

    // 共享黑板（跨Agent通信）
    private final Blackboard blackboard;

    // 各Agent的独立上下文（懒加载）
    private final Map<String, AgentContext> agentContexts;
    private final AgentRegistry agentRegistry;

    // 度量收集
    private final OrchestrationMetrics metrics;
    private final Instant startTime;

    // 取消信号
    private volatile boolean cancelled = false;

    /** 获取或创建AgentContext（懒加载，复用） */
    public AgentContext getAgentContext(String agentName) {
        return agentContexts.computeIfAbsent(agentName, name -> {
            Agent agent = agentRegistry.get(name)
                .orElseThrow(() -> new AgentNotFoundException(name));
            return AgentContext.builder()
                .agentId(name)
                .sessionId(this.orchestrationId)
                .orchestrationId(this.orchestrationId)
                .model(agent.getMetadata().model())
                .memory(agent.getMemory())
                .build();
        });
    }

    /** 向黑板发布消息 */
    public void postToBlackboard(Message msg) {
        blackboard.post(msg);
    }

    /** 检查取消信号 */
    public void checkCancelled() {
        if (cancelled) throw new OrchestrationCancelledException(orchestrationId);
    }
}
```

### 2.3 `OrchestrationResult`

```java
package com.agentflow.orchestration;

public class OrchestrationResult {

    private final String orchestrationId;
    private final OrchestrationStatus status;
    private final String finalOutput;
    private final List<AgentExecutionRecord> executionRecords;
    private final TokenUsage totalTokenUsage;
    private final long durationMillis;
    private final Map<String, Object> metadata;

    /**
     * 每个Agent的执行记录
     */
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

    /** 获取某个Agent的结果 */
    public Optional<AgentResponse> getAgentResult(String agentName) {
        return executionRecords.stream()
            .filter(r -> r.agentName().equals(agentName))
            .map(AgentExecutionRecord::output)
            .findFirst();
    }

    /** 聚合Token用量 */
    public TokenUsage getTotalTokenUsage() {
        return executionRecords.stream()
            .map(r -> r.output().getTokenUsage())
            .filter(Objects::nonNull)
            .reduce(TokenUsage::merge)
            .orElse(TokenUsage.empty());
    }
}
```

---

## 3. PipelineOrchestrator（顺序编排）

### 3.1 状态机

```
                    ┌─────────────────────────────┐
                    │         PIPELINE             │
                    └─────────────────────────────┘

  [IDLE] ──start()──▶ [RUNNING] ──agent_done──▶ [RUNNING]
      ▲                    │                        │
      │                    │ agent_failed           │ all_done
      │                    ▼                        ▼
      │              [FAILED]                  [COMPLETED]
      │                    │
      │    ┌───────────────┼───────────────┐
      │    │               │               │
      │  retry?        fallback?       propagate?
      │    │               │               │
      │    ▼               ▼               ▼
      │ [retry current] [skip agent]    [FAILED]
      │    │               │
      │    └───────────────┘
      │            │
      └────────────┘
```

### 3.2 完整实现

```java
package com.agentflow.orchestration.pipeline;

public class PipelineOrchestrator implements Orchestrator {

    private final List<Agent> pipeline;
    private final PipelineConfig config;
    private volatile OrchestrationStatus status = OrchestrationStatus.IDLE;

    // 配置项
    public record PipelineConfig(
        boolean failFast,              // 快速失败(true)还是继续执行(false)
        int maxRetriesPerAgent,        // 每个Agent最大重试次数
        long agentTimeoutMillis,       // 单个Agent超时
        boolean passFullContext,       // 是否传递完整上下文(而不仅是上一个输出)
        AgentResultMergeStrategy mergeStrategy // 结果合并策略
    ) {
        public static PipelineConfig defaults() {
            return new PipelineConfig(true, 0, 60_000, false,
                AgentResultMergeStrategy.LAST_ONLY);
        }
    }

    public enum AgentResultMergeStrategy {
        LAST_ONLY,      // 只传递上一个Agent的输出
        CONCATENATE,    // 拼接所有前置Agent输出
        SUMMARIZE       // 先用LLM总结前置Agent输出
    }

    @Override
    public OrchestrationResult orchestrate(OrchestrationContext context) {
        status = OrchestrationStatus.RUNNING;
        List<AgentExecutionRecord> records = new ArrayList<>();
        Message currentMessage = context.getInitialMessage();
        TokenUsage totalUsage = TokenUsage.empty();

        for (int i = 0; i < pipeline.size(); i++) {
            Agent agent = pipeline.get(i);
            AgentContext agentCtx = context.getAgentContext(agent.getMetadata().name());

            // 构建输入消息（基于合并策略）
            Message agentInput = buildInputMessage(currentMessage, records, i);

            // 执行Agent（带重试）
            AgentResponse response = executeWithRetry(agent, agentCtx, agentInput, records);

            records.add(new AgentExecutionRecord(
                agent.getMetadata().name(), agent.getMetadata().role(), i,
                agentInput, response, response.getDurationMillis(),
                Instant.now(), Instant.now() // 简化
            ));

            if (response.getTokenUsage() != null) {
                totalUsage = totalUsage.merge(response.getTokenUsage());
            }

            // 失败处理
            if (response.getStatus() == AgentResponse.Status.ERROR) {
                if (config.failFast()) {
                    status = OrchestrationStatus.FAILED;
                    return OrchestrationResult.failed(context.getOrchestrationId(),
                        records, totalUsage, "Agent failed: " + agent.getMetadata().name());
                }
                // 非failFast模式：继续执行下一个Agent
                currentMessage = Message.user("Previous agent failed. Continue with: " + 
                    context.getInitialMessage().getContent());
                continue;
            }

            // 当前输出作为下一个的输入
            currentMessage = Message.user(response.getContent());
        }

        status = OrchestrationStatus.COMPLETED;
        return OrchestrationResult.completed(context.getOrchestrationId(), records,
            totalUsage, currentMessage.getContent());
    }

    private AgentResponse executeWithRetry(Agent agent, AgentContext ctx, 
                                            Message input, List<AgentExecutionRecord> records) {
        Exception lastException = null;
        for (int attempt = 0; attempt <= config.maxRetriesPerAgent(); attempt++) {
            try {
                CompletableFuture<AgentResponse> future = 
                    agent.receiveAsync(ctx, input);
                return future.get(config.agentTimeoutMillis(), TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                lastException = e;
                if (attempt < config.maxRetriesPerAgent()) {
                    log.warn("Agent {} timeout, retrying ({}/{})", 
                        agent.getMetadata().name(), attempt + 1, config.maxRetriesPerAgent());
                }
            } catch (Exception e) {
                lastException = e;
                if (attempt < config.maxRetriesPerAgent()) {
                    log.warn("Agent {} failed, retrying ({}/{})", 
                        agent.getMetadata().name(), attempt + 1, config.maxRetriesPerAgent(), e);
                }
            }
        }
        return AgentResponse.error("Max retries exceeded: " + 
            (lastException != null ? lastException.getMessage() : "unknown"));
    }

    private Message buildInputMessage(Message current, 
                                       List<AgentExecutionRecord> records, int index) {
        return switch (config.mergeStrategy()) {
            case LAST_ONLY -> current;
            case CONCATENATE -> {
                StringBuilder sb = new StringBuilder(context.getInitialMessage().getContent());
                sb.append("\n\n--- Previous Agent Outputs ---\n");
                for (int j = 0; j < records.size(); j++) {
                    sb.append("[").append(records.get(j).agentName()).append("]: ")
                      .append(records.get(j).output().getContent()).append("\n");
                }
                yield Message.user(sb.toString());
            }
            case SUMMARIZE -> {
                // 如果管道中有Summarizer Agent，使用它来压缩前置输出
                // 否则退化为CONCATENATE
                yield current;  // 简化
            }
        };
    }
}
```

---

## 4. MapReduceOrchestrator（并行编排）

### 4.1 架构图

```
                        ┌─────────────────┐
                        │  Orchestrator    │
                        │  (Map-Reduce)    │
                        └────────┬────────┘
                                 │
              ┌──────────────────┼──────────────────┐
              │                  │                  │
    ┌─────────▼─────────┐ ┌─────▼──────┐  ┌───────▼────────┐
    │    Worker A       │ │  Worker B  │  │   Worker C     │
    │ (CompletableFuture)│ │(Completable│  │(Completable    │
    │                   │ │  Future)   │  │  Future)       │
    └─────────┬─────────┘ └─────┬──────┘  └───────┬────────┘
              │                  │                  │
              └──────────────────┼──────────────────┘
                                 │
                      ┌──────────▼──────────┐
                      │   ResultCollector   │
                      │  (收集Map结果)       │
                      └──────────┬──────────┘
                                 │
                      ┌──────────▼──────────┐
                      │    Reducer Agent    │
                      │  (合并生成最终结果)  │
                      └─────────────────────┘
```

### 4.2 完整实现

```java
package com.agentflow.orchestration.mapreduce;

public class MapReduceOrchestrator implements Orchestrator {

    private final List<Agent> workers;
    private final Agent reducer;
    private final MapReduceConfig config;
    private final ExecutorService executorService;

    public record MapReduceConfig(
        long workerTimeoutMillis,          // 每个Worker超时
        long totalTimeoutMillis,           // 整体超时
        int maxParallelism,                // 最大并行度
        boolean failOnAnyWorkerFailure,    // 任一Worker失败即失败
        String reducePrompt,               // Reduce阶段的提示词模板
        ReduceStrategy reduceStrategy      // 合并策略
    ) {
        public static MapReduceConfig defaults() {
            return new MapReduceConfig(60_000, 300_000, 
                Runtime.getRuntime().availableProcessors(), false,
                "Please synthesize the following results:", ReduceStrategy.CONCAT);
        }
    }

    public enum ReduceStrategy {
        CONCAT,       // 简单拼接
        SUMMARIZE,    // 让Reducer Agent总结
        VOTE,         // 少数服从多数
        HIERARCHICAL  // 分层Reduce（大量Worker时）
    }

    @Override
    public OrchestrationResult orchestrate(OrchestrationContext context) {
        Message task = context.getInitialMessage();

        // === Map 阶段：并行分发 ===
        List<CompletableFuture<AgentExecutionRecord>> mapFutures = workers.stream()
            .map(worker -> CompletableFuture.supplyAsync(() -> {
                context.checkCancelled();
                AgentContext workerCtx = context.getAgentContext(worker.getMetadata().name());
                long start = System.currentTimeMillis();

                try {
                    AgentResponse response = worker.receiveAsync(workerCtx, task)
                        .get(config.workerTimeoutMillis(), TimeUnit.MILLISECONDS);

                    return new AgentExecutionRecord(
                        worker.getMetadata().name(), AgentRole.WORKER,
                        0, task, response,
                        System.currentTimeMillis() - start,
                        Instant.ofEpochMilli(start), Instant.now()
                    );
                } catch (TimeoutException e) {
                    return new AgentExecutionRecord(
                        worker.getMetadata().name(), AgentRole.WORKER,
                        0, task, AgentResponse.error("Worker timeout"),
                        System.currentTimeMillis() - start,
                        Instant.ofEpochMilli(start), Instant.now()
                    );
                } catch (Exception e) {
                    return new AgentExecutionRecord(
                        worker.getMetadata().name(), AgentRole.WORKER,
                        0, task, AgentResponse.error(e.getMessage()),
                        System.currentTimeMillis() - start,
                        Instant.ofEpochMilli(start), Instant.now()
                    );
                }
            }, executorService))
            .toList();

        // 等待所有Worker完成（带整体超时）
        List<AgentExecutionRecord> mapRecords;
        try {
            CompletableFuture<Void> allFutures = CompletableFuture.allOf(
                mapFutures.toArray(new CompletableFuture[0]));
            allFutures.get(config.totalTimeoutMillis(), TimeUnit.MILLISECONDS);
            mapRecords = mapFutures.stream()
                .map(CompletableFuture::join)
                .collect(Collectors.toList());
        } catch (TimeoutException e) {
            // 超时：取消未完成的Future
            mapFutures.forEach(f -> f.cancel(true));
            mapRecords = mapFutures.stream()
                .filter(CompletableFuture::isDone)
                .map(CompletableFuture::join)
                .collect(Collectors.toList());
            log.warn("MapReduce timeout: collected {}/{} worker results", 
                mapRecords.size(), workers.size());
        } catch (Exception e) {
            return OrchestrationResult.failed(context.getOrchestrationId(), 
                mapRecords, TokenUsage.empty(), "Map phase failed: " + e.getMessage());
        }

        // 检查是否有必要的结果
        if (config.failOnAnyWorkerFailure() && 
            mapRecords.stream().anyMatch(r -> r.output().getStatus() == AgentResponse.Status.ERROR)) {
            return OrchestrationResult.failed(context.getOrchestrationId(),
                mapRecords, TokenUsage.empty(), "One or more workers failed");
        }

        // === Reduce 阶段：合并结果 ===
        Message reduceInput = buildReduceInput(task, mapRecords);
        AgentContext reducerCtx = context.getAgentContext(reducer.getMetadata().name());

        try {
            AgentResponse reduceResponse = reducer.receiveAsync(reducerCtx, reduceInput)
                .get(config.totalTimeoutMillis(), TimeUnit.MILLISECONDS);

            List<AgentExecutionRecord> allRecords = new ArrayList<>(mapRecords);
            allRecords.add(new AgentExecutionRecord(
                reducer.getMetadata().name(), AgentRole.WORKER,
                mapRecords.size(), reduceInput, reduceResponse,
                reduceResponse.getDurationMillis(), Instant.now(), Instant.now()
            ));

            return OrchestrationResult.completed(context.getOrchestrationId(),
                allRecords, aggregateTokenUsage(allRecords), reduceResponse.getContent());
        } catch (Exception e) {
            return OrchestrationResult.failed(context.getOrchestrationId(),
                mapRecords, TokenUsage.empty(), "Reduce phase failed: " + e.getMessage());
        }
    }

    private Message buildReduceInput(Message task, List<AgentExecutionRecord> mapRecords) {
        StringBuilder sb = new StringBuilder();
        sb.append("## Original Task\n").append(task.getContent()).append("\n\n");
        sb.append("## Worker Results\n");

        for (int i = 0; i < mapRecords.size(); i++) {
            AgentExecutionRecord record = mapRecords.get(i);
            sb.append("### Result ").append(i + 1)
              .append(" from ").append(record.agentName()).append("\n");
            sb.append(record.output().getContent()).append("\n\n");
        }

        sb.append("## Instructions\n");
        sb.append(config.reducePrompt());
        return Message.user(sb.toString());
    }
}
```

---

## 5. RouterOrchestrator（路由编排）

### 5.1 路由策略

```java
package com.agentflow.orchestration.router;

/**
 * 路由策略接口
 */
public interface RoutingStrategy {

    /** 根据消息和上下文决定目标Agent */
    RoutingDecision route(Message message, AgentContext context, List<Agent> candidates);
}

public record RoutingDecision(
    String targetAgentName,     // 目标Agent
    double confidence,           // 置信度 0.0-1.0
    String reason,               // 路由原因
    Map<String, Object> metadata
) {}
```

### 5.2 内置路由策略

```java
/** LLM驱动的路由：让Router Agent自行决策 */
public class LLMRoutingStrategy implements RoutingStrategy {

    private final Agent routerAgent;

    @Override
    public RoutingDecision route(Message message, AgentContext context, List<Agent> candidates) {
        // 构造路由决策prompt
        String prompt = buildRoutingPrompt(message, candidates);
        AgentResponse decision = routerAgent.receive(context, Message.user(prompt));

        // 从响应中解析目标Agent
        String target = decision.getMetadata("target");
        double confidence = Double.parseDouble(decision.getMetadata("confidence"));
        return new RoutingDecision(target, confidence, decision.getContent(), Map.of());
    }

    private String buildRoutingPrompt(Message message, List<Agent> candidates) {
        StringBuilder sb = new StringBuilder();
        sb.append("You are a router. Based on the user's message, select the most appropriate agent.\n\n");
        sb.append("## Available Agents:\n");
        for (Agent agent : candidates) {
            sb.append("- **").append(agent.getMetadata().name()).append("**: ")
              .append(agent.getMetadata().description()).append("\n");
            sb.append("  Tags: ").append(String.join(", ", agent.getMetadata().tags())).append("\n");
        }
        sb.append("\n## User Message:\n").append(message.getContent()).append("\n\n");
        sb.append("Respond with JSON: {\"target\": \"agent_name\", \"confidence\": 0.95, \"reason\": \"...\"}");
        return sb.toString();
    }
}

/** 基于Tag匹配的路由 */
public class TagBasedRoutingStrategy implements RoutingStrategy {

    @Override
    public RoutingDecision route(Message message, AgentContext context, List<Agent> candidates) {
        // 从消息元数据或内容中提取意图Tag
        Set<String> intentTags = extractIntentTags(message);

        // 找出匹配度最高的Agent
        Agent bestMatch = null;
        int bestScore = 0;
        for (Agent agent : candidates) {
            int score = computeMatchScore(intentTags, agent.getMetadata().tags());
            if (score > bestScore) {
                bestScore = score;
                bestMatch = agent;
            }
        }

        if (bestMatch == null) {
            throw new RoutingException("No agent matched tags: " + intentTags);
        }
        return new RoutingDecision(bestMatch.getMetadata().name(), 
            bestScore / (double) intentTags.size(), "Tag match", Map.of());
    }

    private int computeMatchScore(Set<String> intentTags, Set<String> agentTags) {
        Set<String> intersection = new HashSet<>(intentTags);
        intersection.retainAll(agentTags);
        return intersection.size();
    }
}

/** 条件表达式路由 */
public class ExpressionRoutingStrategy implements RoutingStrategy {

    private final Map<String, String> conditions; // condition expression -> agent name

    @Override
    public RoutingDecision route(Message message, AgentContext context, List<Agent> candidates) {
        for (Map.Entry<String, String> entry : conditions.entrySet()) {
            if (evaluateExpression(entry.getKey(), message, context)) {
                return new RoutingDecision(entry.getValue(), 1.0, 
                    "Expression matched: " + entry.getKey(), Map.of());
            }
        }
        throw new RoutingException("No condition matched");
    }

    private boolean evaluateExpression(String expr, Message msg, AgentContext ctx) {
        // 支持简单的表达式：content.contains('keyword')、metadata['key'] == 'value'等
        // 使用SpEL或自定义简单解析器
        return SimpleExpressionEvaluator.evaluate(expr, msg, ctx);
    }
}
```

### 5.3 RouterOrchestrator 完整实现

```java
@Slf4j
public class RouterOrchestrator implements Orchestrator {

    private final RoutingStrategy routingStrategy;
    private final Map<String, Agent> routeTable;
    private final RouterConfig config;

    public record RouterConfig(
        boolean routeOnce,              // 单次路由(true)还是链路路由(false)
        RoutingStrategy fallbackStrategy, // 路由失败时的降级策略
        Agent defaultAgent               // 默认Agent（所有路由失败时使用）
    ) {}

    @Override
    public OrchestrationResult orchestrate(OrchestrationContext context) {
        List<AgentExecutionRecord> records = new ArrayList<>();
        Message currentMessage = context.getInitialMessage();
        String currentAgent = null;

        for (int hop = 0; hop < config.routeOnce() ? 1 : 10; hop++) {
            context.checkCancelled();

            // 路由决策
            RoutingDecision decision;
            try {
                decision = routingStrategy.route(currentMessage, 
                    context.getAgentContext(currentAgent), 
                    new ArrayList<>(routeTable.values()));
            } catch (RoutingException e) {
                if (config.defaultAgent() != null) {
                    decision = new RoutingDecision(
                        config.defaultAgent().getMetadata().name(), 0.0, 
                        "Fallback to default", Map.of());
                } else {
                    return OrchestrationResult.failed(context.getOrchestrationId(),
                        records, TokenUsage.empty(), "Routing failed: " + e.getMessage());
                }
            }

            // 执行目标Agent
            Agent target = routeTable.get(decision.targetAgentName());
            if (target == null) {
                return OrchestrationResult.failed(context.getOrchestrationId(),
                    records, TokenUsage.empty(), 
                    "Agent not found in route table: " + decision.targetAgentName());
            }

            AgentContext agentCtx = context.getAgentContext(target.getMetadata().name());
            AgentResponse response = target.receive(agentCtx, currentMessage);

            records.add(new AgentExecutionRecord(
                target.getMetadata().name(), AgentRole.WORKER,
                hop, currentMessage, response, response.getDurationMillis(),
                Instant.now(), Instant.now()
            ));

            // 如果Agent标记为最终回答，结束路由
            if (response.isFinal()) {
                return OrchestrationResult.completed(context.getOrchestrationId(),
                    records, aggregateTokenUsage(records), response.getContent());
            }

            // 获取下一跳
            String nextHop = response.getMetadata("next_agent");
            if (nextHop != null) {
                currentAgent = nextHop;
                currentMessage = Message.user(response.getContent());
            } else {
                // 无下一跳，结束
                return OrchestrationResult.completed(context.getOrchestrationId(),
                    records, aggregateTokenUsage(records), response.getContent());
            }
        }

        // 达到最大跳数
        return OrchestrationResult.completed(context.getOrchestrationId(),
            records, aggregateTokenUsage(records), 
            "Max routing hops reached. Last response: " + 
            (records.isEmpty() ? "none" : records.get(records.size()-1).output().getContent()));
    }
}
```

---

## 6. SupervisorOrchestrator（分层编排）

### 6.1 完整实现

```java
package com.agentflow.orchestration.supervisor;

@Slf4j
public class SupervisorOrchestrator implements Orchestrator {

    private final Agent supervisor;
    private final List<Agent> workers;
    private final SupervisorConfig config;

    public record SupervisorConfig(
        int maxIterations,                   // 最大迭代次数
        boolean allowReassignment,           // 允许将任务重新分配
        long iterationTimeoutMillis,         // 每轮迭代超时
        SupervisorPromptBuilder promptBuilder // Supervisor的Prompt构建器
    ) {
        public static SupervisorConfig defaults() {
            return new SupervisorConfig(10, true, 120_000, 
                SupervisorPromptBuilder.defaultBuilder());
        }
    }

    @Override
    public OrchestrationResult orchestrate(OrchestrationContext context) {
        AgentContext supervisorCtx = context.getAgentContext(supervisor.getMetadata().name());
        List<AgentExecutionRecord> records = new ArrayList<>();
        Message task = context.getInitialMessage();

        for (int iteration = 0; iteration < config.maxIterations(); iteration++) {
            context.checkCancelled();

            // Step 1: Supervisor分析状态，决定下一步
            String supervisorPrompt = config.promptBuilder()
                .buildSupervisorPrompt(task, records, workers, iteration, config.maxIterations());

            AgentResponse supervisorDecision = supervisor.receive(
                supervisorCtx, Message.user(supervisorPrompt));

            // Step 2: 检查是否为最终答案
            if (supervisorDecision.isFinal() || 
                supervisorDecision.getMetadata("action").equals("FINISH")) {
                records.add(createRecord(supervisor, iteration, 
                    Message.user(supervisorPrompt), supervisorDecision));
                return OrchestrationResult.completed(context.getOrchestrationId(),
                    records, aggregateTokenUsage(records), 
                    supervisorDecision.getContent());
            }

            // Step 3: 解析任务分配
            String assignedWorkerName = supervisorDecision.getMetadata("assignee");
            String subtask = supervisorDecision.getMetadata("subtask");

            if (assignedWorkerName == null || subtask == null) {
                log.warn("Supervisor returned invalid delegation: assignee={}, subtask={}", 
                    assignedWorkerName, subtask);
                continue;
            }

            // Step 4: 找到Worker并执行
            Agent worker = findWorker(assignedWorkerName);
            AgentContext workerCtx = context.getAgentContext(worker.getMetadata().name());
            AgentResponse workerResult = worker.receive(workerCtx, Message.user(subtask));

            records.add(createRecord(worker, iteration, Message.user(subtask), workerResult));

            // Step 5: 反馈结果给Supervisor（下一轮迭代）
            task = Message.user(String.format("""
                ## Task Status Update
                Worker: %s
                Subtask: %s
                Result: %s
                
                ## Remaining
                Please review the result and decide the next action.
                """, assignedWorkerName, subtask, workerResult.getContent()));
        }

        // 达到最大迭代次数
        AgentResponse finalResponse = forceFinish(supervisor, supervisorCtx, task);
        records.add(createRecord(supervisor, config.maxIterations(), task, finalResponse));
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

    /** 强制Supervisor给出最终答案 */
    private AgentResponse forceFinish(Agent supervisor, AgentContext ctx, Message task) {
        return supervisor.receive(ctx, 
            Message.user("TIME LIMIT REACHED. Please provide your final answer now:\n" + 
                task.getContent()));
    }
}
```

### 6.2 Supervisor Prompt Builder

```java
public class SupervisorPromptBuilder {

    public String buildSupervisorPrompt(Message task, List<AgentExecutionRecord> history,
                                         List<Agent> workers, int currentIteration, int maxIterations) {
        StringBuilder sb = new StringBuilder();
        sb.append("""
            ## Role
            You are a Supervisor Agent responsible for coordinating a team of specialized workers
            to complete a complex task.
            
            """);

        sb.append("## Original Task\n").append(task.getContent()).append("\n\n");

        // 列出所有Worker
        sb.append("## Your Team\n");
        for (Agent worker : workers) {
            sb.append("- **").append(worker.getMetadata().name()).append("**: ")
              .append(worker.getMetadata().description()).append("\n");
        }

        // 历史记录
        if (!history.isEmpty()) {
            sb.append("\n## Work Completed So Far\n");
            for (AgentExecutionRecord record : history) {
                sb.append("### Iteration - ").append(record.agentName()).append("\n");
                sb.append("Task: ").append(record.input().getContent()).append("\n");
                sb.append("Result: ").append(record.output().getContent()).append("\n\n");
            }
        }

        // 控制指令
        sb.append(String.format("""
            ## Instructions
            - Current iteration: %d/%d
            - Available actions:
              - "DELEGATE": Assign a subtask to a worker (specify assignee and subtask)
              - "FINISH": Task is complete, provide final answer
            
            Respond with JSON format:
            {
              "action": "DELEGATE" | "FINISH",
              "assignee": "worker_name" (for DELEGATE),
              "subtask": "detailed task description" (for DELEGATE),
              "reason": "your reasoning"
            }
            """, currentIteration + 1, maxIterations));

        return sb.toString();
    }
}
```

---

## 7. CollaborativeOrchestrator（对话协作编排）

### 7.1 完整实现

```java
@Slf4j
public class CollaborativeOrchestrator implements Orchestrator {

    private final List<Agent> participants;
    private final Blackboard blackboard;
    private final CollaborativeConfig config;

    public record CollaborativeConfig(
        int maxRounds,                    // 最大讨论轮数
        DiscussionMode mode,             // 讨论模式
        String topicPrompt,              // 讨论主题模板
        ConsensusStrategy consensusStrategy // 达成共识的策略
    ) {
        public static CollaborativeConfig defaults() {
            return new CollaborativeConfig(5, DiscussionMode.ROUND_ROBIN,
                "Discuss the following topic and reach a conclusion:", 
                ConsensusStrategy.FACILITATOR);
        }
    }

    public enum DiscussionMode {
        ROUND_ROBIN,    // 轮转发言
        FREE_FORM,      // 自由发言（Agent自主决定是否发言）
        MODERATED       // 由Facilitator控制发言顺序
    }

    public enum ConsensusStrategy {
        FACILITATOR,    // 由Facilitator判断是否达成共识
        MAJORITY,       // 多数Agent同意
        UNANIMOUS,      // 全票通过
        TIMEOUT         // 超时自动结束
    }

    @Override
    public OrchestrationResult orchestrate(OrchestrationContext context) {
        // 发布初始任务到黑板
        blackboard.post(context.getInitialMessage());
        List<AgentExecutionRecord> records = new ArrayList<>();

        for (int round = 0; round < config.maxRounds(); round++) {
            context.checkCancelled();

            if (config.mode() == DiscussionMode.ROUND_ROBIN) {
                // 轮转发言
                for (Agent agent : participants) {
                    AgentResponse response = processParticipantRound(
                        agent, context, round);
                    records.add(createRecord(agent, round, 
                        Message.user("Round " + round), response));

                    // 检查是否达成共识
                    if (response.isFinal() || 
                        config.consensusStrategy() == ConsensusStrategy.TIMEOUT) {
                        return OrchestrationResult.completed(context.getOrchestrationId(),
                            records, aggregateTokenUsage(records), response.getContent());
                    }
                }
            } else if (config.mode() == DiscussionMode.MODERATED) {
                // TODO: 实现Moderated模式
            } else {
                // FREE_FORM: 并行处理所有Agent
                List<CompletableFuture<AgentResponse>> futures = participants.stream()
                    .map(agent -> processParticipantAsync(agent, context, round))
                    .toList();
                // ... 处理结果
            }
        }

        // 超时：返回最后的讨论状态
        String summary = summarizeDiscussion(records);
        return OrchestrationResult.completed(context.getOrchestrationId(),
            records, aggregateTokenUsage(records), summary);
    }

    private AgentResponse processParticipantRound(Agent agent, 
                                                   OrchestrationContext context, int round) {
        AgentContext agentCtx = context.getAgentContext(agent.getMetadata().name());

        // 从黑板读取当前讨论内容
        List<Message> discussionContent = blackboard.read(agent.getMetadata().name());
        String roundPrompt = buildRoundPrompt(agent, discussionContent, round);

        AgentResponse response = agent.receive(agentCtx, Message.user(roundPrompt));

        // 发布Agent的发言到黑板
        blackboard.post(Message.assistant(response.getContent(), null));

        return response;
    }

    private String buildRoundPrompt(Agent agent, List<Message> discussion, int round) {
        StringBuilder sb = new StringBuilder();
        sb.append("## Round ").append(round + 1).append(" Discussion\n\n");
        sb.append("### Recent Discussion\n");
        for (Message msg : discussion) {
            sb.append("[").append(msg.getRole()).append("]: ")
              .append(msg.getContent()).append("\n\n");
        }
        sb.append(String.format("""
            ### Your Turn
            You are **%s** (%s).
            Based on the discussion above, provide your perspective.
            If you think a consensus is reached, state your final conclusion.
            """, agent.getMetadata().name(), agent.getMetadata().description()));
        return sb.toString();
    }
}
```

---

## 8. 错误处理与容错策略

### 8.1 统一错误处理框架

```java
package com.agentflow.orchestration.error;

public interface ErrorHandler {

    /** 判断能否处理该异常 */
    boolean canHandle(Throwable error, OrchestrationContext context);

    /** 处理异常并返回恢复策略 */
    ErrorRecovery handle(Throwable error, OrchestrationContext context);
}

public record ErrorRecovery(
    RecoveryAction action,
    String message,
    Map<String, Object> parameters
) {}

public enum RecoveryAction {
    RETRY,           // 重试当前步骤
    SKIP,            // 跳过当前步骤继续
    FALLBACK,        // 使用降级Agent
    FAIL,            // 终止编排
    RETRY_WITH_BACKOFF // 指数退避重试
}

/** 内置错误处理器 */
@Component
public class DefaultErrorHandler implements ErrorHandler {

    private final Map<Class<? extends Throwable>, RecoveryAction> actionMap;

    public DefaultErrorHandler() {
        actionMap = new HashMap<>();
        actionMap.put(AgentTimeoutException.class, RecoveryAction.RETRY);
        actionMap.put(ModelRateLimitException.class, RecoveryAction.RETRY_WITH_BACKOFF);
        actionMap.put(AgentNotFoundException.class, RecoveryAction.FAIL);
        actionMap.put(ToolExecutionException.class, RecoveryAction.SKIP);
    }

    @Override
    public ErrorRecovery handle(Throwable error, OrchestrationContext context) {
        RecoveryAction action = actionMap.getOrDefault(
            error.getClass(), RecoveryAction.FAIL);
        return new ErrorRecovery(action, error.getMessage(), Map.of(
            "maxRetries", 3,
            "backoffMs", 1000
        ));
    }
}
```

---

## 9. 编排流程的监控

### 9.1 `OrchestrationMetrics`

```java
public class OrchestrationMetrics {

    private final MeterRegistry meterRegistry;
    private final String orchestrationId;

    public void recordAgentStart(String agentName) {
        meterRegistry.counter("orchestration.agent.start", 
            "orchestrationId", orchestrationId,
            "agent", agentName).increment();
    }

    public void recordAgentCompletion(String agentName, long durationMs, TokenUsage usage) {
        meterRegistry.timer("orchestration.agent.duration",
            "agent", agentName).record(durationMs, TimeUnit.MILLISECONDS);
        meterRegistry.counter("orchestration.agent.tokens",
            "agent", agentName, "type", "input").increment(usage.getInputTokens());
        meterRegistry.counter("orchestration.agent.tokens",
            "agent", agentName, "type", "output").increment(usage.getOutputTokens());
    }

    public void recordAgentError(String agentName, String errorType) {
        meterRegistry.counter("orchestration.agent.error",
            "agent", agentName, "error", errorType).increment();
    }
}
```

---

## 10. 扩展点：自定义编排器

```java
/**
 * 实现Orchestrator接口即可注册为自定义编排器
 * OrchestratorFactory会自动发现
 */
@Component
public class CustomOrchestrator implements Orchestrator {

    @Override
    public OrchestrationMode getMode() {
        return OrchestrationMode.CUSTOM;  // 或在@Orchestrate中引用bean名称
    }

    @Override
    public OrchestrationResult orchestrate(OrchestrationContext context) {
        // 自定义编排逻辑
        // 可组合使用PipelineOrchestrator、RouterOrchestrator等
    }
}
```
