# 轻量级多Agent编排框架 - 项目设计文档

> **状态**: Draft v1.0  
> **作者**: -  
> **日期**: 2026-05-06

---

## 目录

1. [项目概述与设计目标](#1-项目概述与设计目标)
2. [核心架构设计](#2-核心架构设计)
3. [Agent定义与注册机制](#3-agent定义与注册机制)
4. [编排引擎设计](#4-编排引擎设计)
5. [记忆管理与上下文共享](#5-记忆管理与上下文共享)
6. [模型适配层设计](#6-模型适配层设计)
7. [ReAct推理循环设计](#7-react推理循环设计)
8. [Spring AI Alibaba集成方案](#8-spring-ai-alibaba集成方案)
9. [核心API/SPI接口定义](#9-核心apisspi接口定义)
10. [开发计划与里程碑](#10-开发计划与里程碑)

---

## 1. 项目概述与设计目标

### 1.1 项目背景

当前AI Agent开发中，开发者需要从零搭建Agent的推理、工具调用、多Agent协作等基础能力。本项目旨在提供一个**轻量级、可扩展的Java多Agent编排框架**，让开发者通过声明式注解和接口即可快速构建多Agent应用，而无需关心底层编排细节。

### 1.2 核心定位

> **通用多Agent编排引擎** — 不绑定任何特定Agent实现或业务领域，提供通用的编排抽象层。

### 1.3 设计目标

| 维度 | 目标 |
|------|------|
| **轻量级** | 单模块库，核心依赖最小化，< 500KB |
| **声明式** | 注解+接口驱动，Spring原生风格 |
| **可扩展** | SPI机制支持自定义编排策略、推理范式、记忆后端 |
| **模型无关** | 统一抽象同时支持云端API和本地模型 |
| **范式灵活** | ReAct为默认范式，支持自定义推理循环 |
| **Spring集成** | 深度整合Spring AI Alibaba生态 |

### 1.4 技术栈

```
Java 17+          基础语言
Spring Boot 3.x   应用框架
Spring AI         模型调用抽象
Spring AI Alibaba 通义系列集成
ReAct             默认推理范式（可扩展）
```

### 1.5 非目标（v1不包含）

- GUI/Web可视化编排Dashboard
- CLI调试工具
- 分布式Agent调度（单JVM内编排）
- Agent市场的发布/订阅机制

---

## 2. 核心架构设计

### 2.1 分层架构

```
┌─────────────────────────────────────────────────────┐
│                   Developer API Layer                 │
│   @Agent  @Tool  @Orchestrate  AgentTemplate         │
├─────────────────────────────────────────────────────┤
│                 Orchestration Engine                  │
│  ┌──────────┬──────────┬──────────┬──────────────┐   │
│  │Pipeline  │MapReduce │ Router   │ Supervisor   │   │
│  │Orch.     │Orch.     │ Orch.    │ Orch.        │   │
│  └──────────┴──────────┴──────────┴──────────────┘   │
│              ┌──────────────┬──────────────┐          │
│              │Collaborative │  Custom SPI  │          │
│              │Orchestrator  │  Extension   │          │
│              └──────────────┴──────────────┘          │
├─────────────────────────────────────────────────────┤
│                 Reasoning Engine                      │
│  ┌──────────┬──────────┬──────────┐                  │
│  │  ReAct   │ Plan-    │ Custom   │                  │
│  │  Loop    │ Execute  │ Loop SPI │                  │
│  └──────────┴──────────┴──────────┘                  │
├────────────────────┬────────────────────────────────┤
│   Memory System    │    Model Adapter Layer          │
│  ┌──────────────┐  │  ┌──────────┬──────────┐       │
│  │Conversation  │  │  │Cloud API │ Local    │       │
│  │Memory        │  │  │Adapter   │ Model    │       │
│  ├──────────────┤  │  │          │ Adapter  │       │
│  │Shared        │  │  ├──────────┼──────────┤       │
│  │Blackboard    │  │  │DashScope │ Ollama   │       │
│  ├──────────────┤  │  │OpenAI .. │ vLLM ..  │       │
│  │Custom SPI    │  │  └──────────┴──────────┘       │
│  └──────────────┘  │                                │
├────────────────────┴────────────────────────────────┤
│              Tool / Function Calling Layer            │
│  ┌──────────┬──────────┬──────────┐                  │
│  │  @Tool   │   MCP    │  RAG /   │                  │
│  │  Local   │ Protocol │  Vector  │                  │
│  └──────────┴──────────┴──────────┘                  │
└─────────────────────────────────────────────────────┘
```

### 2.2 核心模块划分

虽为单模块库，内部按包结构清晰分层：

```
com.agentframework
├── api                    // 开发者API（注解、接口）
│   ├── annotation         // @Agent, @Tool, @Orchestrate
│   ├── Agent              // Agent核心接口
│   ├── Tool               // Tool接口
│   └── Memory             // Memory接口
├── orchestration          // 编排引擎
│   ├── Orchestrator       // 编排器接口
│   ├── pipeline           // 顺序编排
│   ├── mapreduce          // 并行编排
│   ├── router             // 路由编排
│   ├── supervisor         // 分层编排
│   └── collaborative      // 对话协作编排
├── reasoning              // 推理引擎
│   ├── ReasoningLoop      // 推理循环接口
│   ├── react              // ReAct实现
│   └── planexecute        // Plan-Execute实现
├── memory                 // 记忆系统
│   ├── ConversationMemory // 对话记忆
│   ├── Blackboard         // 共享黑板
│   └── store              // 记忆存储后端
├── model                  // 模型适配层
│   ├── ModelProvider      // 模型提供者SPI
│   ├── cloud              // 云端适配
│   └── local              // 本地适配
├── tool                   // 工具层
│   ├── ToolRegistry       // 工具注册中心
│   └── mcp                // MCP协议支持
├── context                // 执行上下文
│   └── AgentContext       // Agent执行上下文
└── config                 // 自动配置
    └── AgentAutoConfig    // Spring Boot自动配置
```

### 2.3 核心数据流

```
                     ┌──────────────┐
                     │  User Input   │
                     └──────┬───────┘
                            │
                     ┌──────▼───────┐
                     │ Orchestrator │  ← 编排引擎选择编排策略
                     └──────┬───────┘
                            │
              ┌─────────────┼─────────────┐
              │             │             │
        ┌─────▼─────┐ ┌─────▼─────┐ ┌─────▼─────┐
        │  Agent A  │ │  Agent B  │ │  Agent C  │  ← 多个Agent协同
        └─────┬─────┘ └─────┬─────┘ └─────┬─────┘
              │             │             │
        ┌─────▼─────┐       │             │
        │ Reasoning │       │             │  ← 每个Agent内部执行推理循环
        │   Loop    │       │             │
        └─────┬─────┘       │             │
              │             │             │
        ┌─────▼─────┐       │             │
        │  Tool     │       │             │  ← 工具调用
        │  Calling  │       │             │
        └─────┬─────┘       │             │
              │             │             │
        ┌─────▼─────┐ ┌─────▼─────┐ ┌─────▼─────┐
        │  Model    │ │  Model    │ │  Model    │  ← 模型访问
        │  Adapter  │ │  Adapter  │ │  Adapter  │
        └───────────┘ └───────────┘ └───────────┘
              │             │             │
        ┌─────▼─────────────▼─────────────▼─────┐
        │         Memory / Blackboard            │  ← 共享记忆黑板
        └───────────────────────────────────────┘
```

---

## 3. Agent定义与注册机制

### 3.1 核心注解

#### `@Agent`

标记一个类为Agent，框架自动发现并注册。

```java
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Component  // 作为Spring Bean自动发现
public @interface Agent {
    
    /** Agent唯一标识 */
    String name();
    
    /** Agent描述（用于路由决策） */
    String description() default "";
    
    /** 推理范式，默认ReAct */
    ReasoningMode reasoningMode() default ReasoningMode.REACT;
    
    /** 使用的模型名称 */
    String model() default "";
    
    /** 能力标签（用于路由匹配） */
    String[] tags() default {};
    
    /** 编排角色 */
    AgentRole role() default AgentRole.WORKER;
}

public enum ReasoningMode {
    REACT,
    PLAN_EXECUTE,
    CUSTOM
}

public enum AgentRole {
    WORKER,   // 执行Agent
    ROUTER,   // 路由Agent
    SUPERVISOR // 主管Agent
}
```

#### `@Tool`

标记方法为Agent可调用的工具。

```java
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Tool {
    
    /** 工具名称 */
    String name();
    
    /** 工具描述（供LLM决策时参考） */
    String description();
    
    /** 参数Schema（可选，自动推导） */
    String[] parameters() default {};
}
```

#### `@Orchestrate`

标记编排流程入口方法。

```java
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Orchestrate {
    
    /** 编排模式 */
    OrchestrationMode mode();
    
    /** 参与的Agent名称列表 */
    String[] agents() default {};
    
    /** 编排器Bean名称（高级自定义） */
    String orchestrator() default "";
}
```

### 3.2 核心接口

#### `Agent` 接口

```java
public interface Agent {
    
    /** Agent唯一标识 */
    String getName();
    
    /** Agent描述 */
    String getDescription();
    
    /** 接收消息并返回响应 */
    AgentResponse receive(AgentContext context, Message message);
    
    /** 获取Agent可用的工具列表 */
    List<ToolDefinition> getTools();
    
    /** 获取Agent的记忆实例 */
    Memory getMemory();
}
```

#### `AgentTemplate` 抽象类（推荐继承）

```java
public abstract class AgentTemplate implements Agent {
    
    protected final ReasoningLoop reasoningLoop;
    protected final ModelProvider modelProvider;
    protected final Memory memory;
    
    @Override
    public AgentResponse receive(AgentContext context, Message message) {
        // 模板方法：处理前钩子 → 推理循环 → 处理后钩子
        preProcess(context, message);
        ReasoningResult result = reasoningLoop.execute(context, message, getTools());
        AgentResponse response = postProcess(context, result);
        memory.save(context, message, response);
        return response;
    }
    
    /** 子类可覆盖的处理前钩子 */
    protected void preProcess(AgentContext context, Message message) {}
    
    /** 子类可覆盖的处理后钩子 */
    protected AgentResponse postProcess(AgentContext context, ReasoningResult result) {
        return AgentResponse.of(result.getFinalAnswer());
    }
}
```

### 3.3 注册与发现机制

```
启动流程:
1. Spring扫描@Component类
2. 检测@Agent注解 → 封装AgentDefinition
3. 检测@Tool注解 → 封装ToolDefinition
4. 注册到AgentRegistry / ToolRegistry
5. OrchestratorFactory根据配置组装编排器
```

**AgentRegistry**:

```java
public interface AgentRegistry {
    void register(Agent agent);
    Agent get(String name);
    List<Agent> findByTags(String... tags);
    List<Agent> findByRole(AgentRole role);
    List<Agent> findAll();
}
```

---

## 4. 编排引擎设计

### 4.1 编排器抽象

```java
public interface Orchestrator {
    
    /** 编排模式标识 */
    OrchestrationMode getMode();
    
    /** 执行编排流程 */
    OrchestrationResult orchestrate(OrchestrationContext context);
}
```

### 4.2 顺序编排 (Pipeline)

多个Agent按固定顺序执行，前一个的输出作为后一个的输入。

```
[A] → [B] → [C] → Result

适用场景：文档处理流水线（解析→分析→总结）
```

```java
public class PipelineOrchestrator implements Orchestrator {
    
    private final List<Agent> pipeline;
    
    @Override
    public OrchestrationResult orchestrate(OrchestrationContext context) {
        Message current = context.getInitialMessage();
        List<AgentResult> results = new ArrayList<>();
        
        for (Agent agent : pipeline) {
            AgentResponse response = agent.receive(context.toAgentContext(), current);
            results.add(new AgentResult(agent.getName(), response));
            current = Message.of(response.getContent());
        }
        
        return new OrchestrationResult(results);
    }
}
```

### 4.3 并行编排 (Map-Reduce)

多个Agent并行处理同一输入，最后汇总结果。

```
        ┌─── [A] ───┐
Input ──┼─── [B] ───┼── Reduce → Result
        └─── [C] ───┘

适用场景：多角度分析、并行搜索
```

```java
public class MapReduceOrchestrator implements Orchestrator {
    
    private final List<Agent> workers;
    private final Agent reducer;
    private final ExecutorService executor;
    
    @Override
    public OrchestrationResult orchestrate(OrchestrationContext context) {
        // Map阶段：并行执行
        List<CompletableFuture<AgentResult>> futures = workers.stream()
            .map(agent -> CompletableFuture.supplyAsync(
                () -> agent.receive(context.toAgentContext(), context.getInitialMessage()), executor)
                .thenApply(r -> new AgentResult(agent.getName(), r)))
            .toList();
        
        List<AgentResult> mapResults = futures.stream()
            .map(CompletableFuture::join).toList();
        
        // Reduce阶段：汇总
        Message reduceInput = buildReduceMessage(mapResults);
        AgentResponse reduceResult = reducer.receive(context.toAgentContext(), reduceInput);
        
        return new OrchestrationResult(mapResults, reduceResult);
    }
}
```

### 4.4 路由编排 (Router)

根据输入条件（如意图分类）动态选择下一个执行的Agent。

```
                    ┌── intent=="search" → [SearchAgent]
Input → [Router] ───┤
                    └── intent=="analyze" → [AnalyzeAgent]

适用场景：意图分发、条件分支
```

```java
public class RouterOrchestrator implements Orchestrator {
    
    private final Agent router;
    private final Map<String, Agent> routeTable;
    
    @Override
    public OrchestrationResult orchestrate(OrchestrationContext context) {
        // 路由Agent决定下一跳
        AgentResponse routingDecision = router.receive(context.toAgentContext(), context.getInitialMessage());
        String targetAgent = routingDecision.getMetadata("target");
        
        Agent target = routeTable.get(targetAgent);
        if (target == null) throw new RoutingException("No agent for route: " + targetAgent);
        
        AgentResponse response = target.receive(context.toAgentContext(), context.getInitialMessage());
        return new OrchestrationResult(response);
    }
}
```

### 4.5 分层编排 (Supervisor)

主Agent（Supervisor）协调多个子Agent（Worker），类似Manager-Worker模式。

```
              ┌── [Worker A] ──┐
[Supervisor] ─┼── [Worker B] ──┼── [Supervisor] → Result
              └── [Worker C] ──┘
       ↑___________________________|
           Supervisor可多次迭代调度
```

```java
public class SupervisorOrchestrator implements Orchestrator {
    
    private final Agent supervisor;
    private final List<Agent> workers;
    private final int maxIterations;
    
    @Override
    public OrchestrationResult orchestrate(OrchestrationContext context) {
        Message task = context.getInitialMessage();
        
        for (int i = 0; i < maxIterations; i++) {
            // Supervisor分解任务并指派
            AgentResponse delegation = supervisor.receive(context.toAgentContext(), task);
            
            if (delegation.isFinal()) return new OrchestrationResult(delegation);
            
            String assignedAgent = delegation.getMetadata("assignee");
            Agent worker = findWorker(assignedAgent);
            AgentResponse workerResult = worker.receive(context.toAgentContext(), 
                Message.of(delegation.getMetadata("subtask")));
            
            // 结果反馈给Supervisor
            task = buildReportMessage(workerResult);
        }
        
        return new OrchestrationResult("Reached max iterations");
    }
}
```

### 4.6 对话协作编排 (Collaborative)

多个Agent通过对话协商完成复杂任务，基于Blackboard共享信息。

```
[Agent A] ←→ [Blackboard] ←→ [Agent B]
                ↕
           [Agent C]

适用场景：复杂问题讨论、多角色辩论
```

```java
public class CollaborativeOrchestrator implements Orchestrator {
    
    private final List<Agent> participants;
    private final Blackboard blackboard;
    private final int maxRounds;
    private final Agent facilitator;
    
    @Override
    public OrchestrationResult orchestrate(OrchestrationContext context) {
        blackboard.post(context.getInitialMessage());
        
        for (int round = 0; round < maxRounds; round++) {
            for (Agent agent : participants) {
                List<Message> boardContent = blackboard.read(agent.getName());
                Message roundMsg = buildRoundMessage(boardContent);
                
                AgentResponse response = agent.receive(context.toAgentContext(), roundMsg);
                blackboard.post(Message.of(response.getContent()));
            }
            
            if (facilitator != null) {
                AgentResponse consensus = facilitator.receive(context.toAgentContext(), 
                    boardContent.get(boardContent.size() - 1));
                if (consensus.isFinal()) return new OrchestrationResult(consensus);
            }
        }
        
        // 最后一轮由Facilitator总结
        return finalizeWithFacilitator(context);
    }
}
```

### 4.7 编排模式选择策略

```java
@Component
public class OrchestratorFactory {
    
    private final AgentRegistry agentRegistry;
    
    public Orchestrator create(OrchestrationConfig config) {
        return switch (config.getMode()) {
            case PIPELINE -> new PipelineOrchestrator(
                config.getAgents().stream().map(agentRegistry::get).toList()
            );
            case MAP_REDUCE -> new MapReduceOrchestrator(
                config.getWorkers().stream().map(agentRegistry::get).toList(),
                agentRegistry.get(config.getReducer())
            );
            case ROUTER -> new RouterOrchestrator(
                agentRegistry.get(config.getRouter()),
                config.getRouteTable().entrySet().stream()
                    .collect(toMap(Map.Entry::getKey, e -> agentRegistry.get(e.getValue())))
            );
            case SUPERVISOR -> new SupervisorOrchestrator(
                agentRegistry.get(config.getSupervisor()),
                config.getWorkers().stream().map(agentRegistry::get).toList(),
                config.getMaxIterations()
            );
            case COLLABORATIVE -> new CollaborativeOrchestrator(
                config.getParticipants().stream().map(agentRegistry::get).toList(),
                blackboard,
                config.getMaxRounds()
            );
        };
    }
}
```

---

## 5. 记忆管理与上下文共享

### 5.1 记忆体系架构

```
┌────────────────────────────────────────────┐
│               Memory System                 │
├────────────────────────────────────────────┤
│  ConversationMemory     Shared Blackboard   │
│  ┌──────────────────┐   ┌──────────────┐   │
│  │ Per-Agent对话历史  │   │ 全局共享信息   │   │
│  │ 消息窗口管理        │   │ 键值存储       │   │
│  │ 摘要压缩           │   │ 版本控制       │   │
│  │ Token计数          │   │ 发布/订阅      │   │
│  └──────────────────┘   └──────────────┘   │
├────────────────────────────────────────────┤
│            Memory Store Backend             │
│  ┌──────────┬───────────┬──────────┐       │
│  │In-Memory │  Redis    │ Database │       │
│  │(default) │  (opt)    │  (opt)   │       │
│  └──────────┴───────────┴──────────┘       │
└────────────────────────────────────────────┘
```

### 5.2 核心接口

```java
public interface Memory {
    void save(AgentContext context, Message input, AgentResponse output);
    List<Message> getHistory(AgentContext context);
    List<Message> getRecentHistory(AgentContext context, int count);
    void clear(AgentContext context);
}

public interface Blackboard {
    void post(Message message);
    void post(String key, Object value);
    List<Message> read(String readerId);
    Optional<Object> get(String key);
    void subscribe(String agentId, Consumer<Message> listener);
    void clear();
}
```

### 5.3 对话记忆特性

- **滑动窗口**: 默认保留最近N轮对话，自动截断
- **摘要压缩**: 旧消息自动压缩为摘要，控制Token消耗
- **记忆隔离**: 每个Agent拥有独立记忆空间，通过Blackboard共享

### 5.4 共享黑板特性

- **全局可读写**: 所有编排中的Agent均可读写
- **发布/订阅**: Agent可订阅特定类型的消息
- **TTL支持**: 消息可设置过期时间
- **版本追踪**: 记录消息版本，支持回滚查看

---

## 6. 模型适配层设计

### 6.1 统一抽象

```java
public interface ModelProvider {
    
    /** 是否支持该模型 */
    boolean supports(String modelName);
    
    /** 同步调用 */
    ModelResponse call(ModelRequest request);
    
    /** 异步调用 */
    CompletableFuture<ModelResponse> callAsync(ModelRequest request);
    
    /** 流式调用 */
    Flux<ModelChunk> stream(ModelRequest request);
}

@Data @Builder
public class ModelRequest {
    private String model;
    private List<Message> messages;
    private List<ToolDefinition> tools;
    private Map<String, Object> parameters;  // temperature, max_tokens etc.
    private AgentContext context;
}

@Data
public class ModelResponse {
    private String content;
    private List<ToolCall> toolCalls;
    private TokenUsage tokenUsage;
    private Map<String, Object> metadata;
}
```

### 6.2 云端API适配

```java
// Spring AI Alibaba DashScope 适配
@Component
public class DashScopeModelProvider implements ModelProvider {
    
    private final DashScopeChatModel chatModel;
    
    @Override
    public boolean supports(String modelName) {
        return modelName.startsWith("qwen") || modelName.startsWith("dashscope");
    }
    
    @Override
    public ModelResponse call(ModelRequest request) {
        // 将框架请求转换为Spring AI Prompt
        Prompt prompt = toSpringAiPrompt(request);
        ChatResponse response = chatModel.call(prompt);
        return toModelResponse(response);
    }
}

// OpenAI适配
@Component
public class OpenAIModelProvider implements ModelProvider {
    // 类似结构，复用Spring AI的OpenAI ChatModel
}

// 通用Spring AI适配（兜底方案）
@Component
public class SpringAIModelProvider implements ModelProvider {
    
    private final Map<String, ChatModel> chatModels;
    
    @Override
    public boolean supports(String modelName) {
        return chatModels.containsKey(modelName);
    }
    
    // 自动适配所有Spring AI支持的模型
}
```

### 6.3 本地模型适配

```java
// Ollama适配
@Component
public class OllamaModelProvider implements ModelProvider {
    
    private final OllamaChatModel ollamaChatModel;
    
    @Override
    public boolean supports(String modelName) {
        return modelName.startsWith("ollama:");
    }
    
    @Override
    public ModelResponse call(ModelRequest request) {
        String model = request.getModel().replace("ollama:", "");
        // 调用Ollama本地API
    }
}

// vLLM适配
@Component
public class VLLMModelProvider implements ModelProvider {
    // OpenAI兼容API，本地vLLM服务
}
```

### 6.4 模型路由

```java
@Component
public class ModelRouter {
    
    private final List<ModelProvider> providers;
    
    /**
     * 根据模型名称自动选择合适的Provider
     * 优先级：精确匹配 > 前缀匹配 > 通配
     */
    public ModelResponse route(ModelRequest request) {
        return providers.stream()
            .filter(p -> p.supports(request.getModel()))
            .findFirst()
            .map(p -> p.call(request))
            .orElseThrow(() -> new ModelNotFoundException(request.getModel()));
    }
}
```

---

## 7. ReAct推理循环设计

### 7.1 ReAct核心流程

```
┌──────────────────────────────────────────┐
│              ReAct Reasoning Loop          │
│                                            │
│  ┌─────────┐    ┌──────────┐              │
│  │ Thought  │───→│  Action  │              │
│  │ (思考)    │←───│  (行动)   │              │
│  └────┬─────┘    └────┬─────┘              │
│       │               │                    │
│       │         ┌─────▼─────┐              │
│       │         │Observation │              │
│       │         │  (观察)    │              │
│       │         └─────┬─────┘              │
│       │               │                    │
│       └───────────────┘                    │
│                    ↓                       │
│            ┌──────────────┐                │
│            │ Final Answer? │── Yes → 结束   │
│            └──────┬───────┘                │
│                   │ No → 继续循环           │
└───────────────────────────────────────────┘
```

### 7.2 推理循环接口

```java
public interface ReasoningLoop {
    
    /** 执行推理循环 */
    ReasoningResult execute(
        AgentContext context,
        Message input,
        List<ToolDefinition> availableTools
    );
    
    /** 推理模式标识 */
    ReasoningMode getMode();
}
```

### 7.3 ReAct实现

```java
@Component
public class ReActReasoningLoop implements ReasoningLoop {
    
    private final ModelRouter modelRouter;
    private final ToolExecutor toolExecutor;
    private final int maxIterations;
    
    @Override
    public ReasoningResult execute(AgentContext context, Message input, 
                                    List<ToolDefinition> availableTools) {
        
        List<ReActStep> steps = new ArrayList<>();
        Message currentMessage = input;
        
        for (int i = 0; i < maxIterations; i++) {
            // Step 1: 调用LLM获取下一步行动
            ModelRequest request = ModelRequest.builder()
                .model(context.getModel())
                .messages(buildMessages(context.getMemory(), currentMessage))
                .tools(availableTools)
                .parameters(buildReActParameters())
                .build();
            
            ModelResponse response = modelRouter.route(request);
            
            // Step 2: 判断是否有工具调用
            if (response.getToolCalls().isEmpty()) {
                // 没有工具调用 → 最终答案
                steps.add(ReActStep.finalAnswer(response.getContent()));
                return ReasoningResult.success(steps, response.getContent());
            }
            
            // Step 3: 执行工具调用
            for (ToolCall toolCall : response.getToolCalls()) {
                ToolResult result = toolExecutor.execute(toolCall);
                
                steps.add(ReActStep.of(
                    response.getContent(),       // Thought
                    toolCall.getFunctionName(),  // Action
                    result.getOutput()           // Observation
                ));
                
                // 将Observation反馈给LLM
                currentMessage = Message.of(formatObservation(result));
            }
        }
        
        // 超过最大迭代次数 → 强制结束
        ModelResponse finalResponse = forceFinalAnswer(context, steps);
        return ReasoningResult.timeout(steps, finalResponse.getContent());
    }
    
    private String buildReActPrompt() {
        return """
            You are a helpful AI assistant. Follow the ReAct framework:
            
            Thought: Analyze the question and decide next action.
            Action: Call a tool if needed using tool_call format.
            Observation: Wait for tool result.
            (Repeat Thought → Action → Observation as needed)
            
            When you have the final answer, respond without tool calls.
            """;
    }
}
```

### 7.4 Plan-Execute范式（扩展示例）

```java
@Component
public class PlanExecuteReasoningLoop implements ReasoningLoop {
    
    @Override
    public ReasoningResult execute(AgentContext context, Message input,
                                    List<ToolDefinition> availableTools) {
        // Phase 1: 制定计划
        String plan = createPlan(context, input);
        List<PlanStep> steps = parsePlan(plan);
        
        // Phase 2: 执行计划
        List<PlanStepResult> results = new ArrayList<>();
        for (PlanStep step : steps) {
            PlanStepResult result = executeStep(context, step, availableTools);
            results.add(result);
            
            // Phase 3: 根据结果决定是否重新规划
            if (result.needsReplan()) {
                steps = replan(context, input, results);
            }
        }
        
        // Phase 4: 汇总结果
        String finalAnswer = synthesizeResults(context, input, results);
        return ReasoningResult.success(null, finalAnswer);
    }
}
```

### 7.5 扩展推理范式

开发者可通过SPI注册自定义推理循环：

```java
@Component
public class CustomReasoningLoop implements ReasoningLoop {
    @Override
    public ReasoningMode getMode() { return ReasoningMode.CUSTOM; }
    
    @Override
    public ReasoningResult execute(AgentContext context, Message input,
                                    List<ToolDefinition> availableTools) {
        // 自定义推理逻辑
    }
}
```

在Agent上使用：
```java
@Agent(name = "customAgent", reasoningMode = ReasoningMode.CUSTOM)
public class MyCustomAgent extends AgentTemplate { ... }
```

---

## 8. Spring AI Alibaba集成方案

### 8.1 集成范围

| 能力 | 集成方式 | 必需性 |
|------|---------|--------|
| DashScope模型调用 | 通过Spring AI Alibaba ChatModel接口 | 可选 |
| Tool/Function Calling | 映射为框架@Tool抽象 | 核心 |
| MCP协议 | 作为Tool的一种接入方式 | 可选 |
| RAG/VectorStore | 作为Memory后端的可选实现 | 可选 |

### 8.2 DashScope深度集成

```java
// 自动配置：检测到DashScope依赖时自动激活
@Configuration
@ConditionalOnClass(DashScopeChatModel.class)
public class DashScopeAutoConfiguration {
    
    @Bean
    @ConditionalOnMissingBean
    public DashScopeModelProvider dashScopeModelProvider(DashScopeChatModel chatModel) {
        return new DashScopeModelProvider(chatModel);
    }
    
    @Bean
    public ModelRouter modelRouter(List<ModelProvider> providers) {
        return new ModelRouter(providers);
    }
}
```

### 8.3 MCP协议支持

```java
// MCP Server作为Tool来源，对Agent透明
@Component
public class MCPToolProvider implements ToolDefinitionProvider {
    
    private final List<McpSyncClient> mcpClients;
    
    @Override
    public List<ToolDefinition> getToolDefinitions() {
        return mcpClients.stream()
            .flatMap(client -> client.listTools().tools().stream())
            .map(this::toToolDefinition)
            .toList();
    }
}

// Agent使用MCP工具与使用@Tool注解工具无差异
@Agent(name = "mcpAgent")
public class MCPEnabledAgent extends AgentTemplate {
    // 自动注入MCP工具，无需特殊处理
}
```

### 8.4 RAG/VectorStore集成

```java
// RAG可用作Agent的Memory增强或Tool
@Agent(name = "ragAgent")
public class RAGAgent extends AgentTemplate {
    
    @Tool(name = "search_knowledge", description = "从知识库检索相关信息")
    public String searchKnowledge(@Param("query") String query) {
        // 通过Spring AI VectorStore进行语义搜索
        List<Document> docs = vectorStore.similaritySearch(
            SearchRequest.query(query).withTopK(5)
        );
        return docs.stream()
            .map(Document::getContent)
            .collect(Collectors.joining("\n\n"));
    }
}
```

### 8.5 自动配置层次

```
Spring Boot Auto-Configuration:
├── AgentAutoConfiguration           // 核心自动配置（始终启用）
├── DashScopeAutoConfiguration       // 条件：DashScope在classpath
├── OpenAIAutoConfiguration          // 条件：OpenAI ChatModel在classpath
├── OllamaAutoConfiguration          // 条件：Ollama在classpath
├── MCPAutoConfiguration             // 条件：MCP依赖存在
└── VectorStoreAutoConfiguration     // 条件：VectorStore Bean存在
```

**最低启动依赖**（零模型也能启动框架）：

```xml
<dependency>
    <groupId>com.agentframework</groupId>
    <artifactId>agent-framework-core</artifactId>
    <version>1.0.0</version>
</dependency>
<!-- 无模型依赖，AgentRegistry等核心功能可用，运行时按需注入ModelProvider -->
```

---

## 9. 核心API/SPI接口定义

### 9.1 总览

```
开发者使用层 (API)              框架扩展层 (SPI)
─────────────────────         ────────────────────
@Agent                        ReasoningLoop
@Tool                         Orchestrator  
@Orchestrate                  ModelProvider
AgentTemplate                 Memory (backend)
AgentContext                  ToolExecutor
OrchestrationConfig           MessageFormat
```

### 9.2 上下文对象

```java
@Data @Builder
public class AgentContext {
    private String agentId;
    private String sessionId;
    private String model;
    private Map<String, Object> attributes;  // 扩展属性
    private Memory memory;
}

@Data @Builder
public class OrchestrationContext {
    private String orchestrationId;
    private Message initialMessage;
    private OrchestrationMode mode;
    private Map<String, Object> parameters;
    private Blackboard blackboard;
    private Map<String, AgentContext> agentContexts;
    
    public AgentContext toAgentContext(String agentId) { ... }
}
```

### 9.3 消息对象

```java
@Data @Builder
public class Message {
    private String id;
    private String role;      // "user" | "assistant" | "system" | "tool"
    private String content;
    private Map<String, Object> metadata;
    private Instant timestamp;
    
    public static Message of(String content) {
        return Message.builder().content(content).timestamp(Instant.now()).build();
    }
}

@Data @Builder
public class AgentResponse {
    private String content;
    private boolean isFinal;
    private List<ToolCall> toolCalls;
    private Map<String, String> metadata;
    private TokenUsage tokenUsage;
    
    public static AgentResponse of(String content) {
        return AgentResponse.builder().content(content).isFinal(true).build();
    }
}
```

### 9.4 编排配置

```java
@Data @Builder
public class OrchestrationConfig {
    private OrchestrationMode mode;
    
    // Pipeline
    private List<String> agents;
    
    // MapReduce
    private List<String> workers;
    private String reducer;
    
    // Router
    private String router;
    private Map<String, String> routeTable;
    
    // Supervisor
    private String supervisor;
    private int maxIterations = 10;
    
    // Collaborative
    private List<String> participants;
    private int maxRounds = 5;
    
    // Common
    private String model;
    private Map<String, Object> parameters;
}
```

### 9.5 SPI扩展点汇总

| SPI接口 | 扩展方向 | 默认实现 |
|---------|---------|---------|
| `Orchestrator` | 自定义编排模式 | 5种内置实现 |
| `ReasoningLoop` | 自定义推理范式 | ReAct, Plan-Execute |
| `ModelProvider` | 接入新模型 | DashScope, OpenAI, Ollama, vLLM |
| `Memory` | 自定义记忆后端 | InMemory, Redis(opt) |
| `ToolExecutor` | 自定义工具执行策略 | DefaultToolExecutor |
| `MessageConverter` | 自定义消息序列化 | JsonMessageConverter |

### 9.6 典型使用示例

```java
@SpringBootApplication
public class DemoApplication {
    
    public static void main(String[] args) {
        SpringApplication.run(DemoApplication.class, args);
    }
    
    // === 定义Agent ===
    
    @Agent(name = "researcher", description = "搜索和收集信息", tags = {"search"})
    public static class ResearcherAgent extends AgentTemplate {
        
        @Tool(name = "web_search", description = "搜索互联网信息")
        public String webSearch(@Param("query") String query) {
            // 实际搜索逻辑
            return "搜索结果: ...";
        }
    }
    
    @Agent(name = "analyst", description = "分析和总结信息", tags = {"analysis"})
    public static class AnalystAgent extends AgentTemplate {
        
        @Tool(name = "calculate", description = "执行数学计算")
        public double calculate(@Param("expression") String expr) {
            // 计算逻辑
        }
    }
    
    @Agent(name = "writer", description = "撰写报告", tags = {"writing"})
    public static class WriterAgent extends AgentTemplate { }
    
    @Agent(name = "router", role = AgentRole.ROUTER, description = "根据任务类型分派")
    public static class RouterAgent extends AgentTemplate {
        @Override
        protected AgentResponse postProcess(AgentContext ctx, ReasoningResult result) {
            String intent = classifyIntent(result.getFinalAnswer());
            return AgentResponse.of(result.getFinalAnswer())
                .withMetadata("target", intent);
        }
    }
    
    // === 使用编排 ===
    
    @Bean
    public CommandLineRunner demo(OrchestratorFactory factory) {
        return args -> {
            // Pipeline编排
            OrchestrationConfig pipelineConfig = OrchestrationConfig.builder()
                .mode(OrchestrationMode.PIPELINE)
                .agents(List.of("researcher", "analyst", "writer"))
                .build();
            
            Orchestrator orchestrator = factory.create(pipelineConfig);
            OrchestrationResult result = orchestrator.orchestrate(
                OrchestrationContext.builder()
                    .initialMessage(Message.of("分析2025年AI Agent的发展趋势"))
                    .build()
            );
            
            System.out.println(result.getFinalOutput());
        };
    }
}
```

---

## 10. 开发计划与里程碑

### 10.1 里程碑概览

```
M1: 核心骨架  ████████░░░░░░░░░░░░  2周
M2: 编排引擎  ████████████████░░░░  4周
M3: 记忆系统  ████████████████████  6周
M4: 生态集成  ████████████████████  8周
M5: 打磨发布  ████████████████████  10周
```

### 10.2 详细计划

#### Milestone 1: 核心骨架（第1-2周）

| 任务 | 产出 | 优先级 |
|------|------|--------|
| 项目工程搭建 | Maven/Gradle项目结构 | P0 |
| @Agent, @Tool注解定义 | 注解+处理链路 | P0 |
| Agent接口/AgentTemplate | 核心抽象 | P0 |
| AgentRegistry/AgentScanner | 自动注册发现 | P0 |
| AgentContext/Message/Object | 基础数据模型 | P0 |
| Spring Boot AutoConfiguration | 开箱即用 | P0 |
| 单元测试覆盖 | >80%覆盖率 | P0 |

#### Milestone 2: 编排引擎（第3-4周）

| 任务 | 产出 | 优先级 |
|------|------|--------|
| Orchestrator接口+Factory | 编排抽象 | P0 |
| PipelineOrchestrator | 顺序编排实现 | P0 |
| MapReduceOrchestrator | 并行编排实现 | P1 |
| RouterOrchestrator | 路由编排实现 | P1 |
| SupervisorOrchestrator | 分层编排实现 | P1 |
| CollaborativeOrchestrator | 对话协作实现 | P2 |
| @Orchestrate注解支持 | 声明式编排 | P0 |
| 编排流程可视化日志 | 调试支持 | P2 |
| 集成测试 | 端到端编排测试 | P0 |

#### Milestone 3: 记忆与推理（第5-6周）

| 任务 | 产出 | 优先级 |
|------|------|--------|
| ConversationMemory实现 | 对话记忆+窗口管理 | P0 |
| 消息摘要压缩 | Token控制 | P1 |
| Blackboard实现 | 共享黑板 | P0 |
| ReasoningLoop接口 | 推理循环抽象 | P0 |
| ReActReasoningLoop | ReAct实现 | P0 |
| PlanExecuteReasoningLoop | Plan-Execute实现 | P1 |
| ToolRegistry + ToolExecutor | 工具调用框架 | P0 |
| InMemory存储后端 | 默认记忆存储 | P1 |
| 集成测试 | 记忆+推理联合测试 | P0 |

#### Milestone 4: 生态集成（第7-8周）

| 任务 | 产出 | 优先级 |
|------|------|--------|
| ModelProvider抽象 | 模型适配SPI | P0 |
| DashScopeModelProvider | 通义系列适配 | P1 |
| OpenAIModelProvider | OpenAI适配 | P1 |
| OllamaModelProvider | 本地模型适配 | P1 |
| ModelRouter | 模型路由 | P0 |
| MCPToolProvider | MCP协议支持 | P1 |
| RAG/VectorStore示例 | RAG集成参考 | P2 |
| Spring AI Alibaba自动配置 | 条件配置 | P1 |
| Sample项目 | 多场景示例 | P0 |
| 集成测试 | 全链路测试 | P0 |

#### Milestone 5: 打磨发布（第9-10周）

| 任务 | 产出 | 优先级 |
|------|------|--------|
| 性能测试与优化 | Benchmark报告 | P1 |
| 错误处理与重试机制 | 容错增强 | P0 |
| API文档 (JavaDoc) | 完整API文档 | P0 |
| 使用文档 (中文) | README + Wiki | P0 |
| Maven Central发布准备 | GPG签名, Sonatype | P1 |
| 安全性审查 | 依赖检查, CVE扫描 | P1 |

### 10.3 技术约束

| 约束项 | 要求 |
|--------|------|
| Java版本 | 17+ (record, sealed class, pattern matching) |
| Spring Boot | 3.2+ |
| Spring AI | 1.0.0-M5+ |
| 核心依赖数 | < 10 (不含Spring Boot) |
| 包装大小 | < 500KB |
| 线程安全 | 核心组件线程安全 |

### 10.4 风险与缓解

| 风险 | 影响 | 缓解措施 |
|------|------|---------|
| Spring AI API不稳定 | 频繁适配 | 通过ModelProvider抽象隔离 |
| ReAct幻觉导致死循环 | 编排卡死 | maxIterations硬限制+超时机制 |
| 并行编排资源耗尽 | OOM | 线程池大小限制+背压机制 |
| MCP协议变动 | 集成失效 | 版本锁定+适配层隔离 |

---

## 附录

### A. Maven坐标（计划）

```xml
<dependency>
    <groupId>com.agentframework</groupId>
    <artifactId>agent-framework-core</artifactId>
    <version>1.0.0</version>
</dependency>
```

### B. 项目名称待定

建议名称（待你确认）：
- `AgentFlow` — 强调编排流
- `MicroAgent` — 强调轻量级
- `SpriteAgent` — 精灵，轻量灵活
- `AgentKit` — 工具包
- 你那边的命名偏好？

---

> **文档版本**: v1.0 | **下次评审**: 待定 | **负责人**: 待定
