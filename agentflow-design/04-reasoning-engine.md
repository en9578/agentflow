# AgentFlow 推理引擎详细设计

> **模块**: `com.agentflow.reasoning` — ReAct / Plan-Execute / 自定义推理循环

---

## 1. 推理引擎架构

```
┌──────────────────────────────────────────────────────────────┐
│                     Reasoning Engine                          │
├──────────────────────────────────────────────────────────────┤
│                                                              │
│  <<interface>>                                               │
│  ┌──────────────────────┐                                    │
│  │   ReasoningLoop      │                                    │
│  │   execute(...)       │                                    │
│  │   getMode()          │                                    │
│  │   supports(model)    │                                    │
│  └──────────┬───────────┘                                    │
│             │                                                │
│    ┌────────┼────────┬──────────────┐                        │
│    ▼        ▼        ▼              ▼                        │
│ ┌──────┐┌──────┐┌──────────┐┌──────────────┐                │
│ │ReAct ││Plan- ││DirectCall││ Custom       │                │
│ │Loop  ││Execute││Loop     ││ Loop (SPI)   │                │
│ └──┬───┘└──┬───┘└────┬─────┘└──────────────┘                │
│    │       │         │                                       │
│    └───────┼─────────┘                                       │
│            │                                                 │
│    ┌───────▼──────────┐                                      │
│    │ ReasoningContext  │  ← 推理上下文                        │
│    └───────┬──────────┘                                      │
│            │                                                 │
│    ┌───────▼──────────┐                                      │
│    │ ReasoningResult   │  ← 推理结果                          │
│    └──────────────────┘                                      │
│                                                              │
│  ┌──────────────────────────────────────────────────────┐    │
│  │              Prompt Engineering Layer                 │    │
│  │  ┌────────────┐ ┌────────────┐ ┌──────────────┐      │    │
│  │  │PromptTempl.│ │PromptBuilder│ │FewShotManager│      │    │
│  │  └────────────┘ └────────────┘ └──────────────┘      │    │
│  └──────────────────────────────────────────────────────┘    │
│                                                              │
└──────────────────────────────────────────────────────────────┘
```

---

## 2. 核心接口

### 2.1 `ReasoningLoop`

```java
package com.agentflow.reasoning;

public interface ReasoningLoop {

    /** 执行推理循环 */
    ReasoningResult execute(
        AgentContext context,
        Message input,
        List<ToolDefinition> availableTools
    );

    /** 流式执行（边推理边输出） */
    default Flux<ReasoningChunk> executeStream(
        AgentContext context,
        Message input,
        List<ToolDefinition> availableTools) {
        return Flux.error(new UnsupportedOperationException("Stream not supported"));
    }

    /** 推理模式标识 */
    ReasoningMode getMode();

    /** 是否支持流式 */
    default boolean supportsStreaming() { return false; }
}

/** 推理过程中的中间块（流式输出） */
public record ReasoningChunk(
    ChunkType type,
    String content,
    ToolCall toolCall
) {
    public enum ChunkType {
        THOUGHT,      // 思考过程
        ACTION,       // 行动决策
        OBSERVATION,  // 观察结果
        FINAL_ANSWER  // 最终答案的一部分
    }
}
```

### 2.2 `ReasoningContext`

```java
public class ReasoningContext {

    private final AgentContext agentContext;
    private final List<ReasoningStep> steps;       // 推理步骤历史
    private final ReasoningStep currentStep;       // 当前步骤（构建中）
    private final ReasoningMetrics metrics;
    private volatile boolean cancelled;

    /** 记录推理步骤 */
    public void recordStep(ReasoningStep step) {
        steps.add(step);
        metrics.recordStep(step.type());
    }

    /** 检查是否应该停止 */
    public boolean shouldStop(int currentIteration, int maxIterations) {
        return cancelled || currentIteration >= maxIterations;
    }

    /** 取消推理 */
    public void cancel() { this.cancelled = true; }
}

/**
 * 单步推理记录
 */
public record ReasoningStep(
    StepType type,          // THOUGHT | ACTION | OBSERVATION | FINAL
    String content,         // 步骤内容
    List<ToolCall> toolCalls, // 工具调用（ACTION阶段）
    List<ToolResult> toolResults, // 工具结果（OBSERVATION阶段）
    TokenUsage tokenUsage,
    Instant timestamp
) {
    public enum StepType {
        THOUGHT, ACTION, OBSERVATION, FINAL
    }

    public static ReasoningStep thought(String content) {
        return new ReasoningStep(StepType.THOUGHT, content, List.of(), List.of(), null, Instant.now());
    }

    public static ReasoningStep action(List<ToolCall> calls) {
        return new ReasoningStep(StepType.ACTION, null, calls, List.of(), null, Instant.now());
    }

    public static ReasoningStep observation(List<ToolResult> results) {
        return new ReasoningStep(StepType.OBSERVATION, null, List.of(), results, null, Instant.now());
    }

    public static ReasoningStep finalAnswer(String answer, TokenUsage usage) {
        return new ReasoningStep(StepType.FINAL, answer, List.of(), List.of(), usage, Instant.now());
    }
}
```

### 2.3 `ReasoningResult`

```java
public class ReasoningResult {

    private final boolean success;
    private final String finalAnswer;
    private final String errorMessage;
    private final List<ReasoningStep> steps;
    private final TokenUsage totalTokenUsage;
    private final long durationMillis;
    private final int totalIterations;

    public static ReasoningResult success(List<ReasoningStep> steps, String finalAnswer,
                                           TokenUsage usage, int iterations, long durationMs) {
        return new ReasoningResult(true, finalAnswer, null, steps, usage, iterations, durationMs);
    }

    public static ReasoningResult error(String message, List<ReasoningStep> steps) {
        return new ReasoningResult(false, null, message, steps, null, 0, 0);
    }

    /** 获取推理过程摘要（用于调试/日志） */
    public String getTrace() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < steps.size(); i++) {
            ReasoningStep step = steps.get(i);
            sb.append(String.format("[Step %d] %s: %s\n", 
                i + 1, step.type(), step.content()));
            if (!step.toolCalls().isEmpty()) {
                for (ToolCall tc : step.toolCalls()) {
                    sb.append(String.format("  → Tool: %s(%s)\n", 
                        tc.functionName(), tc.arguments()));
                }
            }
        }
        return sb.toString();
    }
}
```

---

## 3. ReAct 推理循环（完整实现）

### 3.1 完整状态机

```
                    ┌────────────────────────────┐
                    │         ReAct Loop          │
                    └────────────────────────────┘

              ┌─────────┐
              │  START   │
              └────┬─────┘
                   │
         ┌─────────▼─────────┐
         │   BUILD PROMPT    │  ← 构建ReAct格式Prompt
         │ (System+Tools+Hist)│
         └─────────┬─────────┘
                   │
         ┌─────────▼─────────┐
    ┌───▶│   CALL LLM       │  ← 调用大模型
    │    └─────────┬─────────┘
    │              │
    │    ┌─────────▼─────────┐
    │    │  PARSE RESPONSE   │
    │    └────┬─────────┬────┘
    │         │         │
    │    hasToolCall?  noToolCall?
    │         │         │
    │    ┌────▼────┐    │
    │    │ EXECUTE │    │
    │    │  TOOLS  │    │
    │    └────┬────┘    │
    │         │         │
    │    ┌────▼────┐    │
    │    │ APPEND  │    │
    │    │OBSERV.  │    │
    │    └────┬────┘    │
    │         │         │
    │    checkLimit?    │
    │    ┌────┴────┐    │
    │    │ under   │    │
    │    │ limit   │    │
    │    └────┬────┘    │
    │         │         │
    │         │    ┌────▼────┐
    │         │    │  FINAL  │
    │         │    │ ANSWER  │
    │         │    └────┬────┘
    │         │         │
    │         │    ┌────▼────┐
    └─────────┘    │  DONE   │
                   └─────────┘
```

### 3.2 ReActReasoningLoop 核心实现

```java
package com.agentflow.reasoning.react;

@Component
@Slf4j
public class ReActReasoningLoop implements ReasoningLoop {

    private final ModelRouter modelRouter;
    private final ToolExecutor toolExecutor;
    private final PromptTemplateEngine promptEngine;
    private final ReActConfig config;

    public record ReActConfig(
        int maxIterations,              // 最大推理步数 (默认15)
        long stepTimeoutMillis,         // 单步超时
        boolean allowParallelTools,     // 是否允许并行执行多个工具
        String systemPrompt,            // 自定义系统提示词
        ReActFormat format,            // ReAct输出格式
        boolean includeThoughtInAnswer  // 最终答案是否包含思考过程
    ) {
        public static ReActConfig defaults() {
            return new ReActConfig(15, 60_000, true,
                null, ReActFormat.XML_TAGS, false);
        }
    }

    public enum ReActFormat {
        /**
         * <thought>...</thought>
         * <action>tool_name</action>
         * <action_input>{"key": "value"}</action_input>
         */
        XML_TAGS,

        /**
         * Thought: ...
         * Action: tool_name
         * Action Input: {"key": "value"}
         */
        MARKDOWN,

        /**
         * 原生OpenAI Function Calling格式
         */
        NATIVE_FUNCTION_CALL
    }

    @Override
    public ReasoningResult execute(AgentContext context, Message input,
                                    List<ToolDefinition> availableTools) {
        long startTime = System.currentTimeMillis();
        List<ReasoningStep> steps = new ArrayList<>();
        TokenUsage totalUsage = TokenUsage.empty();

        // 初始化消息列表
        List<Message> messages = new ArrayList<>();
        messages.add(buildSystemPrompt(availableTools));
        messages.addAll(buildInitialMessages(context, input));

        for (int iteration = 0; iteration < config.maxIterations(); iteration++) {
            if (Thread.currentThread().isInterrupted()) {
                return forceFinish(messages, steps, totalUsage, startTime, context);
            }

            // Step 1: 调用LLM
            ModelRequest request = ModelRequest.builder()
                .model(resolveModel(context))
                .messages(new ArrayList<>(messages))
                .tools(convertToFunctionDefinitions(availableTools))
                .parameters(Map.of(
                    "temperature", 0.1,   // 低温度提高确定性
                    "max_tokens", 4096
                ))
                .build();

            ModelResponse response;
            try {
                response = modelRouter.route(request);
                totalUsage = totalUsage.merge(response.getTokenUsage());
            } catch (Exception e) {
                log.error("LLM call failed at iteration {}: {}", iteration, e.getMessage());
                // 将错误反馈给LLM
                messages.add(Message.system("Error: " + e.getMessage() + ". Please try again."));
                steps.add(ReasoningStep.observation(List.of(
                    ToolResult.failure("llm_call", e.getMessage(), 0))));
                continue;
            }

            // Step 2: 解析响应
            if (config.format() == ReActFormat.NATIVE_FUNCTION_CALL) {
                return handleNativeFunctionCall(response, messages, steps, 
                    totalUsage, startTime, context, availableTools, iteration);
            } else {
                // XML_TAGS 或 MARKDOWN 格式
                ParsedReAct parsed = parseReActResponse(response.getContent(), config.format());
                steps.add(ReasoningStep.thought(parsed.thought()));

                // 2a: 如果有工具调用
                if (!parsed.actions().isEmpty()) {
                    // 记录Action步骤
                    List<ToolCall> toolCalls = parsed.actions().stream()
                        .map(a -> ToolCall.of(a.name(), a.arguments()))
                        .toList();
                    steps.add(ReasoningStep.action(toolCalls));

                    // 执行工具（可选并行）
                    List<ToolResult> results = executeTools(toolCalls, availableTools);
                    steps.add(ReasoningStep.observation(results));

                    // 将Observation反馈给LLM
                    for (int i = 0; i < toolCalls.size(); i++) {
                        messages.add(Message.assistant(
                            formatToolCallMessage(parsed), null));
                        messages.add(Message.toolResult(
                            toolCalls.get(i).functionName(),
                            results.get(i).output(),
                            response.getContent()));
                    }
                } else {
                    // 2b: 无工具调用 → 最终答案
                    steps.add(ReasoningStep.finalAnswer(parsed.finalAnswer(), 
                        response.getTokenUsage()));
                    return ReasoningResult.success(steps, parsed.finalAnswer(),
                        totalUsage, iteration + 1, System.currentTimeMillis() - startTime);
                }
            }
        }

        // 达到最大迭代次数 → 强制结束
        return forceFinish(messages, steps, totalUsage, startTime, context);
    }

    /**
     * 原生Function Calling处理
     */
    private ReasoningResult handleNativeFunctionCall(
            ModelResponse response, List<Message> messages,
            List<ReasoningStep> steps, TokenUsage totalUsage,
            long startTime, AgentContext context,
            List<ToolDefinition> availableTools, int iteration) {

        // 将assistant消息添加到对话历史
        messages.add(Message.assistant(response.getContent(), null));

        if (response.getToolCalls().isEmpty()) {
            // 无工具调用 → 最终答案
            steps.add(ReasoningStep.finalAnswer(response.getContent(), 
                response.getTokenUsage()));
            return ReasoningResult.success(steps, response.getContent(),
                totalUsage, iteration + 1, System.currentTimeMillis() - startTime);
        }

        // 有工具调用
        steps.add(ReasoningStep.action(response.getToolCalls()));

        // 执行工具
        List<ToolResult> results = config.allowParallelTools() ?
            executeToolsParallel(response.getToolCalls(), availableTools) :
            executeToolsSequential(response.getToolCalls(), availableTools);

        steps.add(ReasoningStep.observation(results));

        // 将工具结果添加到对话历史
        for (ToolResult result : results) {
            messages.add(Message.toolResult(
                findToolCallName(response.getToolCalls(), result.toolCallId()),
                result.output(),
                response.getContent()));
        }

        // 继续循环（在execute()方法中）
        return null;  // 由调用方继续循环
    }

    /**
     * 并行执行多个工具
     */
    private List<ToolResult> executeToolsParallel(List<ToolCall> calls, 
                                                   List<ToolDefinition> tools) {
        if (calls.size() == 1) return executeToolsSequential(calls, tools);

        List<CompletableFuture<ToolResult>> futures = calls.stream()
            .map(call -> CompletableFuture.supplyAsync(() -> {
                long start = System.currentTimeMillis();
                try {
                    String result = toolExecutor.execute(call, tools);
                    return ToolResult.success(call.id(), result, 
                        System.currentTimeMillis() - start);
                } catch (Exception e) {
                    return ToolResult.failure(call.id(), e.getMessage(), 
                        System.currentTimeMillis() - start);
                }
            }))
            .toList();

        return futures.stream()
            .map(CompletableFuture::join)
            .collect(Collectors.toList());
    }

    /**
     * 强制结束：让LLM基于当前信息给出最终答案
     */
    private ReasoningResult forceFinish(List<Message> messages, 
                                         List<ReasoningStep> steps,
                                         TokenUsage totalUsage, long startTime,
                                         AgentContext context) {
        log.warn("ReAct loop reached max iterations, forcing final answer");

        messages.add(Message.system("""
            MAX ITERATIONS REACHED. 
            You MUST provide your final answer now based on the information gathered so far.
            Do NOT call any more tools. Give your best answer.
            """));

        ModelRequest finalRequest = ModelRequest.builder()
            .model(resolveModel(context))
            .messages(messages)
            .parameters(Map.of("temperature", 0.1))
            .build();

        try {
            ModelResponse finalResponse = modelRouter.route(finalRequest);
            totalUsage = totalUsage.merge(finalResponse.getTokenUsage());
            String answer = extractFinalAnswer(finalResponse.getContent(), config.format());
            steps.add(ReasoningStep.finalAnswer(answer, finalResponse.getTokenUsage()));
            return ReasoningResult.success(steps, answer, totalUsage, 
                config.maxIterations(), System.currentTimeMillis() - startTime);
        } catch (Exception e) {
            return ReasoningResult.error("Failed to generate final answer: " + 
                e.getMessage(), steps);
        }
    }

    // ========== 解析方法 ==========

    private ParsedReAct parseReActResponse(String content, ReActFormat format) {
        return switch (format) {
            case XML_TAGS -> parseXmlFormat(content);
            case MARKDOWN -> parseMarkdownFormat(content);
            case NATIVE_FUNCTION_CALL -> parseNativeFormat(content);
        };
    }

    private ParsedReAct parseXmlFormat(String content) {
        String thought = extractTag(content, "thought");
        List<ParsedAction> actions = new ArrayList<>();
        
        // 支持多个<action>块
        Pattern actionPattern = Pattern.compile(
            "<action>(.*?)</action>\\s*<action_input>(.*?)</action_input>", Pattern.DOTALL);
        Matcher matcher = actionPattern.matcher(content);
        
        while (matcher.find()) {
            String name = matcher.group(1).trim();
            String inputJson = matcher.group(2).trim();
            try {
                @SuppressWarnings("unchecked")
                Map<String, Object> args = new ObjectMapper().readValue(inputJson, Map.class);
                actions.add(new ParsedAction(name, args));
            } catch (JsonProcessingException e) {
                log.warn("Failed to parse action input JSON: {}", inputJson);
                actions.add(new ParsedAction(name, Map.of("raw", inputJson)));
            }
        }
        
        // 如果没有action标签，提取最终答案
        String finalAnswer = actions.isEmpty() ? 
            content.replaceAll("<thought>.*?</thought>", "").trim() : null;
        
        return new ParsedReAct(thought != null ? thought : "", actions, finalAnswer);
    }

    private ParsedReAct parseMarkdownFormat(String content) {
        String thought = extractMarkdownSection(content, "Thought:");
        List<ParsedAction> actions = new ArrayList<>();
        
        Pattern actionPattern = Pattern.compile(
            "Action:\\s*(.+?)\\nAction Input:\\s*(.+?)(?=\\n(?:Thought:|Action:|Observation:|$))", 
            Pattern.DOTALL);
        Matcher matcher = actionPattern.matcher(content);
        
        while (matcher.find()) {
            String name = matcher.group(1).trim();
            String input = matcher.group(2).trim();
            try {
                Map<String, Object> args = new ObjectMapper().readValue(input, Map.class);
                actions.add(new ParsedAction(name, args));
            } catch (JsonProcessingException e) {
                actions.add(new ParsedAction(name, Map.of("raw", input)));
            }
        }
        
        String finalAnswer = actions.isEmpty() ? 
            content.replaceAll("Thought:.*?(?=\\n|$)", "").trim() : null;
        
        return new ParsedReAct(thought, actions, finalAnswer);
    }

    // ========== Prompt构建 ==========

    private Message buildSystemPrompt(List<ToolDefinition> tools) {
        if (config.systemPrompt() != null) {
            return Message.system(config.systemPrompt());
        }

        StringBuilder sb = new StringBuilder();
        sb.append("""
            You are a helpful AI assistant that uses the ReAct (Reasoning + Acting) framework.
            
            Follow this structure for each step:
            
            1. Thought: Analyze the question and decide your next action.
            2. Action: Call a tool if needed (see available tools below).
            3. Observation: Wait for the tool result.
            4. (Repeat Thought → Action → Observation as needed)
            5. Final Answer: Provide the final answer to the user.
            
            """);

        if (config.format() == ReActFormat.XML_TAGS) {
            sb.append("""
                Format your response using XML tags:
                <thought>your reasoning here</thought>
                <action>tool_name</action>
                <action_input>{"param1": "value1"}</action_input>
                
                When you have the final answer, respond directly without XML tags.
                """);
        }

        sb.append("\n## Available Tools\n");
        for (ToolDefinition tool : tools) {
            sb.append(formatToolDescription(tool));
        }

        return Message.system(sb.toString());
    }
}

/** ReAct解析结果 */
record ParsedReAct(String thought, List<ParsedAction> actions, String finalAnswer) {}
record ParsedAction(String name, Map<String, Object> arguments) {}
```

---

## 4. Plan-Execute 推理循环

### 4.1 状态机

```
                    ┌──────────────────────────────┐
                    │     Plan-Execute Loop         │
                    └──────────────────────────────┘

              ┌─────────┐
              │  START   │
              └────┬─────┘
                   │
         ┌─────────▼─────────┐
         │   CREATE PLAN     │  ← Planner Agent: 分解任务为步骤列表
         └─────────┬─────────┘
                   │
         ┌─────────▼─────────┐
    ┌───▶│ EXECUTE NEXT STEP │  ← 执行当前步骤
    │    └─────────┬─────────┘
    │              │
    │    ┌─────────▼─────────┐
    │    │ EVALUATE RESULT   │  ← 评估结果
    │    └────┬─────────┬────┘
    │         │         │
    │    success?    failure?
    │         │         │
    │    ┌────▼────┐    │
    │    │ NEXT    │    │
    │    │ STEP?   │    │
    │    └──┬──┬──┘    │
    │  yes│  │no   ┌───▼──────┐
    │     │  │     │ REPLAN   │  ← 重新规划
    │     │  │     └──┬───────┘
    │     │  │        │
    │     │  │        ▼
    │     │  │   [go to EXECUTE]
    │     │  │
    │     │  └──────────┐
    │     │             │
    │     │      ┌──────▼──────┐
    │     │      │  SYNTHESIZE │  ← 汇总所有步骤结果
    │     │      └──────┬──────┘
    │     │             │
    │     │      ┌──────▼──────┐
    └─────┘      │    DONE     │
                 └─────────────┘
```

### 4.2 完整实现

```java
@Component
@Slf4j
public class PlanExecuteReasoningLoop implements ReasoningLoop {

    private final ModelRouter modelRouter;
    private final ToolExecutor toolExecutor;
    private final PlanExecuteConfig config;

    public record PlanExecuteConfig(
        int maxPlanSteps,         // 计划最大步骤数
        int maxReplans,           // 最大重新规划次数
        long stepTimeoutMillis,   // 单步超时
        double replanThreshold    // 触发重新规划的阈值
    ) {
        public static PlanExecuteConfig defaults() {
            return new PlanExecuteConfig(20, 3, 120_000, 0.7);
        }
    }

    @Override
    public ReasoningResult execute(AgentContext context, Message input,
                                    List<ToolDefinition> availableTools) {
        long startTime = System.currentTimeMillis();
        List<ReasoningStep> steps = new ArrayList<>();
        TokenUsage totalUsage = TokenUsage.empty();

        // Phase 1: 制定计划
        Plan plan = createPlan(context, input, availableTools);
        steps.add(ReasoningStep.thought("Plan: " + plan.summary()));
        log.info("Created plan with {} steps: {}", plan.steps().size(), plan.summary());

        // Phase 2: 执行计划
        List<PlanStepResult> stepResults = new ArrayList<>();
        int replanCount = 0;

        for (int stepIndex = 0; stepIndex < plan.steps().size(); stepIndex++) {
            PlanStep step = plan.steps().get(stepIndex);

            try {
                // 执行步骤
                String stepPrompt = buildStepPrompt(step, stepResults, input);
                ModelRequest request = ModelRequest.builder()
                    .model(resolveModel(context))
                    .messages(List.of(Message.user(stepPrompt)))
                    .tools(convertToFunctionDefinitions(availableTools))
                    .build();

                ModelResponse response = modelRouter.route(request);
                totalUsage = totalUsage.merge(response.getTokenUsage());

                // 执行步骤中的工具调用
                List<ToolResult> toolResults = executeToolCallsIfAny(
                    response.getToolCalls(), availableTools);

                PlanStepResult result = new PlanStepResult(
                    step.id(), true, response.getContent(), 
                    toolResults, response.getTokenUsage());
                stepResults.add(result);

                steps.add(ReasoningStep.action(List.of(
                    ToolCall.of("execute_step_" + step.id(), 
                        Map.of("description", step.description())))));

                // Phase 3: 评估是否需要重新规划
                if (shouldReplan(stepResults, replanCount)) {
                    replanCount++;
                    plan = replan(context, input, plan, stepResults, replanCount);
                    log.info("Replanned ({}): {}", replanCount, plan.summary());
                    stepIndex = -1;  // 重新开始
                    stepResults.clear();
                }
            } catch (Exception e) {
                log.error("Step {} execution failed: {}", step.id(), e.getMessage());
                PlanStepResult failedResult = new PlanStepResult(
                    step.id(), false, "Failed: " + e.getMessage(), 
                    List.of(), null);
                stepResults.add(failedResult);

                if (replanCount < config.maxReplans()) {
                    replanCount++;
                    plan = replan(context, input, plan, stepResults, replanCount);
                    stepIndex = -1;
                    stepResults.clear();
                }
            }
        }

        // Phase 4: 汇总结果
        String finalAnswer = synthesizeResults(context, input, plan, stepResults);
        steps.add(ReasoningStep.finalAnswer(finalAnswer, totalUsage));

        return ReasoningResult.success(steps, finalAnswer, totalUsage,
            plan.steps().size(), System.currentTimeMillis() - startTime);
    }

    private Plan createPlan(AgentContext context, Message input, 
                             List<ToolDefinition> tools) {
        String planningPrompt = String.format("""
            ## Task
            %s
            
            ## Available Tools
            %s
            
            ## Instruction
            Create a step-by-step plan to accomplish this task.
            Each step should be a concrete action that can be executed.
            
            Respond with JSON:
            {
              "summary": "brief plan description",
              "steps": [
                {"id": "step_1", "description": "...", "expected_output": "..."},
                ...
              ]
            }
            """, input.getContent(), formatToolsForPrompt(tools));

        ModelResponse response = modelRouter.route(ModelRequest.builder()
            .model(resolveModel(context))
            .messages(List.of(Message.user(planningPrompt)))
            .build());

        return parsePlan(response.getContent());
    }

    private String synthesizeResults(AgentContext context, Message input,
                                      Plan plan, List<PlanStepResult> results) {
        String synthesisPrompt = String.format("""
            ## Original Task
            %s
            
            ## Plan
            %s
            
            ## Execution Results
            %s
            
            ## Instruction
            Synthesize a comprehensive final answer based on the execution results.
            """, input.getContent(), plan.summary(), formatResults(results));

        ModelResponse response = modelRouter.route(ModelRequest.builder()
            .model(resolveModel(context))
            .messages(List.of(Message.user(synthesisPrompt)))
            .build());

        return response.getContent();
    }

    private boolean shouldReplan(List<PlanStepResult> results, int replanCount) {
        if (replanCount >= config.maxReplans()) return false;
        
        long failures = results.stream().filter(r -> !r.success()).count();
        double failureRate = (double) failures / Math.max(results.size(), 1);
        return failureRate > config.replanThreshold();
    }
}

record Plan(String summary, List<PlanStep> steps) {}
record PlanStep(String id, String description, String expectedOutput) {}
record PlanStepResult(String stepId, boolean success, String output, 
                       List<ToolResult> toolResults, TokenUsage tokenUsage) {}
```

---

## 5. DirectCall 推理循环（最简单模式）

```java
@Component
public class DirectCallReasoningLoop implements ReasoningLoop {

    private final ModelRouter modelRouter;

    @Override
    public ReasoningMode getMode() {
        return ReasoningMode.DIRECT;
    }

    @Override
    public ReasoningResult execute(AgentContext context, Message input,
                                    List<ToolDefinition> availableTools) {
        long startTime = System.currentTimeMillis();

        List<Message> messages = new ArrayList<>();
        messages.add(Message.system("You are a helpful assistant. Answer the user's question directly."));
        messages.add(input);

        ModelRequest request = ModelRequest.builder()
            .model(resolveModel(context))
            .messages(messages)
            .tools(convertToFunctionDefinitions(availableTools))
            .build();

        ModelResponse response = modelRouter.route(request);

        List<ReasoningStep> steps = List.of(
            ReasoningStep.finalAnswer(response.getContent(), response.getTokenUsage())
        );

        return ReasoningResult.success(steps, response.getContent(),
            response.getTokenUsage(), 1, System.currentTimeMillis() - startTime);
    }
}
```

---

## 6. Prompt模板引擎

```java
@Component
public class PromptTemplateEngine {

    /**
     * 模板变量替换
     * 支持格式: {{variableName}} 和 {% if condition %}...{% endif %}
     */
    public String render(String template, Map<String, Object> variables) {
        String result = template;

        // 简单变量替换
        for (Map.Entry<String, Object> entry : variables.entrySet()) {
            result = result.replace("{{" + entry.getKey() + "}}", 
                String.valueOf(entry.getValue()));
        }

        // 条件渲染 {% if varName %}...{% endif %}
        result = processConditionals(result, variables);

        return result;
    }

    /** 加载classpath下的模板文件 */
    public String loadTemplate(String templateName) {
        try {
            InputStream is = getClass().getResourceAsStream(
                "/agentflow/prompts/" + templateName + ".txt");
            if (is == null) {
                throw new IllegalArgumentException("Template not found: " + templateName);
            }
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

/**
 * Few-shot示例管理器
 */
@Component
public class FewShotManager {

    private final Map<String, List<FewShotExample>> examples = new ConcurrentHashMap<>();

    public record FewShotExample(String input, String expectedOutput, 
                                  String reasoning, List<String> tags) {}

    /** 注册示例 */
    public void register(String category, FewShotExample example) {
        examples.computeIfAbsent(category, k -> new ArrayList<>()).add(example);
    }

    /** 根据相似度检索最相关的示例 */
    public List<FewShotExample> retrieve(String query, String category, int topK) {
        List<FewShotExample> categoryExamples = examples.getOrDefault(category, List.of());
        // 简单关键词匹配（可升级为Embedding相似度搜索）
        return categoryExamples.stream()
            .filter(e -> e.tags().stream().anyMatch(query::contains))
            .limit(topK)
            .collect(Collectors.toList());
    }

    /** 生成Few-shot Prompt */
    public String buildFewShotPrompt(String query, String category, int topK) {
        List<FewShotExample> relevant = retrieve(query, category, topK);
        if (relevant.isEmpty()) return "";

        StringBuilder sb = new StringBuilder();
        sb.append("## Examples\n\n");
        for (int i = 0; i < relevant.size(); i++) {
            FewShotExample ex = relevant.get(i);
            sb.append(String.format("### Example %d\n", i + 1));
            sb.append("**Input**: ").append(ex.input()).append("\n");
            sb.append("**Reasoning**: ").append(ex.reasoning()).append("\n");
            sb.append("**Output**: ").append(ex.expectedOutput()).append("\n\n");
        }
        sb.append("Now apply this pattern to the following question:\n\n");
        return sb.toString();
    }
}
```

---

## 7. 推理引擎度量与调试

```java
@Component
public class ReasoningMetrics {

    private final MeterRegistry meterRegistry;

    public void recordStep(ReasoningStep.StepType type) {
        meterRegistry.counter("reasoning.steps", "type", type.name()).increment();
    }

    public void recordIterations(int count) {
        meterRegistry.summary("reasoning.iterations").record(count);
    }

    public void recordTokenUsage(TokenUsage usage) {
        meterRegistry.counter("reasoning.tokens", "type", "input")
            .increment(usage.getInputTokens());
        meterRegistry.counter("reasoning.tokens", "type", "output")
            .increment(usage.getOutputTokens());
    }
}

/**
 * 推理过程可视化（调试用）
 */
@Component
public class ReasoningTracer {

    private final boolean enabled = true;  // 可通过配置关闭

    public void trace(ReasoningResult result) {
        if (!enabled) return;

        log.info("""
            
            ╔══════════════════════════════════════════════════════╗
            ║              Reasoning Trace                        ║
            ╠══════════════════════════════════════════════════════╣
            ║ Success: {:<10}  Duration: {}ms  Iterations: {:<4} ║
            ║ Total Tokens: input={} output={}                     ║
            ╠══════════════════════════════════════════════════════╣
            {}
            ╚══════════════════════════════════════════════════════╝
            """,
            result.isSuccess(),
            result.getDurationMillis(),
            result.getTotalIterations(),
            result.getTotalTokenUsage() != null ? result.getTotalTokenUsage().getInputTokens() : 0,
            result.getTotalTokenUsage() != null ? result.getTotalTokenUsage().getOutputTokens() : 0,
            formatSteps(result.getSteps())
        );
    }
}
```

---

## 8. 扩展点：自定义推理循环

```java
/**
 * 实现ReasoningLoop接口即可注册自定义推理范式
 * Agent上设置 reasoningMode = CUSTOM 时会自动选择
 */
@Component
public class TreeOfThoughtReasoningLoop implements ReasoningLoop {

    @Override
    public ReasoningMode getMode() {
        return ReasoningMode.CUSTOM;
    }

    @Override
    public ReasoningResult execute(AgentContext context, Message input,
                                    List<ToolDefinition> availableTools) {
        // 实现Tree-of-Thought推理：
        // 1. 生成多个候选思路 (BFS/DFS)
        // 2. 评估每个思路的可行性
        // 3. 选择最优路径继续探索
        // 4. 回溯到分支点重新尝试
        // ...
    }
}
```
