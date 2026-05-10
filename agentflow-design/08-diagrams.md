# AgentFlow 类图与时序图

> 使用 PlantUML 语法，可在 https://www.plantuml.com 在线渲染

---

## 1. 核心类图（完整）

```plantuml
@startuml AgentFlow Core Class Diagram

skinparam packageStyle rectangle

' ============ 注解层 ============
package "com.agentflow.core.annotation" {
    annotation Agent {
        + name(): String
        + description(): String
        + reasoningMode(): ReasoningMode
        + model(): String
        + tags(): String[]
        + role(): AgentRole
        + enabled(): boolean
        + order(): int
        + maxConcurrency(): int
        + timeoutMillis(): long
    }
    
    annotation Tool {
        + name(): String
        + description(): String
        + onError(): ToolErrorStrategy
        + timeoutMillis(): long
        + requiresLLMProcessing(): boolean
    }
    
    annotation Param {
        + value(): String
        + description(): String
        + required(): boolean
        + defaultValue(): String
        + enumValues(): String[]
    }
    
    annotation Orchestrate {
        + mode(): OrchestrationMode
        + agents(): String[]
        + orchestrator(): String
        + maxIterations(): int
        + timeoutMillis(): long
    }
    
    enum ReasoningMode {
        REACT
        PLAN_EXECUTE
        DIRECT
        CUSTOM
    }
    
    enum AgentRole {
        WORKER
        ROUTER
        SUPERVISOR
        OBSERVER
    }
    
    enum OrchestrationMode {
        PIPELINE
        MAP_REDUCE
        ROUTER
        SUPERVISOR
        COLLABORATIVE
    }
    
    enum ToolErrorStrategy {
        THROW
        RETURN_ERROR
        RETRY
        SKIP
    }
}

' ============ 核心接口 ============
package "com.agentflow.core" {
    interface Agent {
        + getMetadata(): AgentMetadata
        + receive(AgentContext, Message): AgentResponse
        + receiveAsync(AgentContext, Message): CompletableFuture
        + getTools(): List<ToolDefinition>
        + onInit(AgentContext): void
        + onDestroy(AgentContext): void
        + canHandle(Message): boolean
    }
    
    abstract class AgentTemplate implements Agent, ApplicationContextAware {
        # metadata: AgentMetadata
        # reasoningLoop: ReasoningLoop
        # modelProvider: ModelProvider
        + receive(AgentContext, Message): AgentResponse
        # preProcess(AgentContext, Message): Message
        # postProcess(AgentContext, ReasoningResult): AgentResponse
        # handleError(AgentContext, Message, Exception): AgentResponse
        + getTools(): List<ToolDefinition>
    }
    
    interface AgentRegistry {
        + register(Agent): void
        + unregister(String): void
        + get(String): Optional<Agent>
        + findByTags(String[]): List<Agent>
        + findByRole(AgentRole): List<Agent>
        + findAll(): Collection<Agent>
        + size(): int
    }
    
    class InMemoryAgentRegistry implements AgentRegistry {
        - agents: ConcurrentHashMap
        - metadataMap: ConcurrentHashMap
        - tagIndex: ConcurrentHashMap
        - roleIndex: ConcurrentHashMap
        - lock: ReadWriteLock
    }
    
    interface ToolRegistry {
        + register(String, ToolDefinition): void
        + getTools(String): List<ToolDefinition>
        + getAllTools(): Map
        + findByName(String): Optional<ToolDefinition>
        + search(String): List<ToolDefinition>
    }
    
    class ToolDefinition {
        + name: String
        + description: String
        + parameters: List<ParameterDefinition>
        - method: Method
        - targetInstance: Object
        + toFunctionSchema(): Map
        + execute(Object[]): String
    }
    
    record AgentMetadata {
        + name: String
        + description: String
        + reasoningMode: ReasoningMode
        + model: String
        + tags: Set<String>
        + role: AgentRole
        + maxConcurrency: int
    }
    
    class AgentContext {
        - agentId: String
        - sessionId: String
        - orchestrationId: String
        - model: String
        - memory: Memory
        - attributes: ConcurrentHashMap
        - parent: AgentContext
        + createChildContext(String): AgentContext
        + getAttribute(String): T
        + setAttribute(String, Object): void
    }
    
    class Message {
        + id: String
        + role: Role
        + content: String
        + metadata: Map
        + timestamp: Instant
        + parentMessageId: String
    }
    
    enum Role {
        SYSTEM
        USER
        ASSISTANT
        TOOL
        SYSTEM_EVENT
    }
    
    class AgentResponse {
        + status: Status
        + content: String
        + isFinal: boolean
        + toolCalls: List<ToolCall>
        + metadata: Map
        + tokenUsage: TokenUsage
    }
    
    enum Status {
        SUCCESS
        ERROR
        TIMEOUT
        CANCELLED
    }
    
    class AgentScanner {
        - registry: AgentRegistry
        - toolRegistry: ToolRegistry
        + postProcessAfterInitialization(Object, String): Object
    }
}

' ============ 编排引擎 ============
package "com.agentflow.orchestration" {
    interface Orchestrator {
        + getMode(): OrchestrationMode
        + orchestrate(OrchestrationContext): OrchestrationResult
        + cancel(): void
        + getStatus(): OrchestrationStatus
    }
    
    class OrchestratorFactory {
        - agentRegistry: AgentRegistry
        + create(OrchestrationConfig): Orchestrator
    }
    
    class OrchestrationContext {
        - orchestrationId: String
        - initialMessage: Message
        - blackboard: Blackboard
        - agentContexts: Map
        + getAgentContext(String): AgentContext
        + postToBlackboard(Message): void
        + checkCancelled(): void
    }
    
    class OrchestrationResult {
        - orchestrationId: String
        - status: OrchestrationStatus
        - finalOutput: String
        - executionRecords: List<AgentExecutionRecord>
        - totalTokenUsage: TokenUsage
    }
    
    class PipelineOrchestrator implements Orchestrator {
        - pipeline: List<Agent>
        - config: PipelineConfig
        + orchestrate(OrchestrationContext): OrchestrationResult
    }
    
    class MapReduceOrchestrator implements Orchestrator {
        - workers: List<Agent>
        - reducer: Agent
        - config: MapReduceConfig
        - executorService: ExecutorService
    }
    
    class RouterOrchestrator implements Orchestrator {
        - routingStrategy: RoutingStrategy
        - routeTable: Map
        - config: RouterConfig
    }
    
    class SupervisorOrchestrator implements Orchestrator {
        - supervisor: Agent
        - workers: List<Agent>
        - config: SupervisorConfig
    }
    
    class CollaborativeOrchestrator implements Orchestrator {
        - participants: List<Agent>
        - blackboard: Blackboard
        - config: CollaborativeConfig
    }
    
    interface ErrorHandler {
        + canHandle(Throwable, OrchestrationContext): boolean
        + handle(Throwable, OrchestrationContext): ErrorRecovery
    }
    
    class DefaultErrorHandler implements ErrorHandler
}

' ============ 推理引擎 ============
package "com.agentflow.reasoning" {
    interface ReasoningLoop {
        + execute(AgentContext, Message, List<ToolDefinition>): ReasoningResult
        + getMode(): ReasoningMode
        + executeStream(...): Flux<ReasoningChunk>
    }
    
    class ReActReasoningLoop implements ReasoningLoop {
        - modelRouter: ModelRouter
        - toolExecutor: ToolExecutor
        - promptEngine: PromptTemplateEngine
        - config: ReActConfig
    }
    
    class PlanExecuteReasoningLoop implements ReasoningLoop {
        - modelRouter: ModelRouter
        - toolExecutor: ToolExecutor
        - config: PlanExecuteConfig
    }
    
    class DirectCallReasoningLoop implements ReasoningLoop
    
    class ReasoningResult {
        + success: boolean
        + finalAnswer: String
        + steps: List<ReasoningStep>
        + totalTokenUsage: TokenUsage
        + durationMillis: long
        + getTrace(): String
    }
    
    class ReasoningStep {
        + type: StepType
        + content: String
        + toolCalls: List<ToolCall>
        + toolResults: List<ToolResult>
    }
    
    class PromptTemplateEngine {
        + render(String, Map): String
        + loadTemplate(String): String
    }
    
    class FewShotManager {
        + register(String, FewShotExample): void
        + retrieve(String, String, int): List
        + buildFewShotPrompt(...): String
    }
}

' ============ 记忆系统 ============
package "com.agentflow.memory" {
    interface Memory {
        + save(AgentContext, Message, AgentResponse): void
        + getHistory(AgentContext): List<Message>
        + getRecentHistory(AgentContext, int): List<Message>
        + compress(AgentContext): void
        + clear(AgentContext): void
    }
    
    class ConversationMemory implements Memory {
        - store: MemoryStore
        - config: ConversationMemoryConfig
    }
    
    interface MemoryStore {
        + append(String, String, Message): void
        + getMessages(String, String): List<Message>
        + saveSummary(String, String, Message): void
        + clear(String): void
    }
    
    class InMemoryMemoryStore implements MemoryStore
    
    class RedisMemoryStore implements MemoryStore
    
    interface Blackboard {
        + post(Message): void
        + post(String, Object): void
        + read(String): List<Message>
        + subscribe(String, Predicate, Consumer): Subscription
        + snapshot(): BlackboardSnapshot
    }
    
    class InMemoryBlackboard implements Blackboard {
        - messages: List<Message>
        - keyValues: ConcurrentHashMap
        - tagIndex: ConcurrentHashMap
        - subscriptions: ConcurrentHashMap
        - readPositions: ConcurrentHashMap
    }
    
    class MemoryCompressor {
        - modelRouter: ModelRouter
        + compress(List<Message>, CompressConfig): String
    }
    
    class TokenBudgetManager {
        - tokenCounter: TokenCounter
        + enforceBudget(List<Message>, long, Config): List<Message>
    }
    
    class TokenCounter {
        + estimateTokens(String): long
        + countTokens(List<Message>): long
    }
}

' ============ 模型适配层 ============
package "com.agentflow.model" {
    interface ModelProvider {
        + getName(): String
        + supports(String): boolean
        + call(ModelRequest): ModelResponse
        + getHealth(): ProviderHealth
        + getPriority(): int
    }
    
    interface StreamingModelProvider extends ModelProvider {
        + stream(ModelRequest): Flux<ModelChunk>
    }
    
    class ModelRouter {
        - providers: List<ModelProvider>
        - config: ModelRouterConfig
        + route(ModelRequest): ModelResponse
        + routeStream(ModelRequest): Flux<ModelChunk>
    }
    
    class DashScopeModelProvider implements ModelProvider
    class OpenAIModelProvider implements ModelProvider
    class OllamaModelProvider implements ModelProvider, StreamingModelProvider
    
    class ModelRequest {
        + model: String
        + messages: List<Message>
        + tools: List<ToolDefinition>
        + parameters: Map
        + timeout: Duration
        + retryConfig: RetryConfig
    }
    
    class ModelResponse {
        + content: String
        + toolCalls: List<ToolCall>
        + tokenUsage: TokenUsage
        + latencyMillis: long
    }
    
    class TokenUsage {
        + inputTokens: long
        + outputTokens: long
        + totalTokens: long
        + merge(TokenUsage): TokenUsage
        + estimateCost(BigDecimal, BigDecimal): BigDecimal
    }
    
    class ModelRateLimiter {
        - limiters: Map<String, RateLimiter>
        + configure(ModelRateLimit): void
        + tryAcquire(String, Duration): boolean
    }
    
    class ModelRetryManager {
        + executeWithRetry(ModelRequest, ModelProvider): ModelResponse
    }
    
    class ModelResponseCache {
        - cache: Cache<String, ModelResponse>
        + generateCacheKey(ModelRequest): String
        + get(String): Optional<ModelResponse>
        + put(String, ModelResponse): void
    }
    
    class TokenCostManager {
        - modelRegistry: Map<String, ModelInfo>
        + estimate(ModelRequest): TokenEstimate
        + estimateCost(ModelRequest, TokenUsage): BigDecimal
    }
}

' ============ 工具层 ============
package "com.agentflow.tool" {
    class ToolExecutor {
        - toolRegistry: ToolRegistry
        - executorService: ExecutorService
        - securityManager: ToolSecurityManager
        + execute(ToolCall, List<ToolDefinition>): String
        + executeBatch(List<ToolCall>, List<ToolDefinition>, boolean): List<ToolResult>
    }
    
    class ToolSecurityManager {
        - checkers: List<PermissionChecker>
        - validators: List<ResultValidator>
        + checkPermission(ToolDefinition, AgentContext): void
        + validateResult(ToolDefinition, String): void
    }
    
    interface ToolDefinitionProvider {
        + getToolDefinitions(): List<ToolDefinition>
        + getName(): String
    }
    
    class MCPToolProvider implements ToolDefinitionProvider {
        - toolRegistry: ToolRegistry
        - clientManager: McpSyncClientManager
    }
    
    class McpSyncClientManager {
        - clients: ConcurrentHashMap
        + register(String, McpSyncClient): void
        + get(String): McpSyncClient
        + healthCheck(): Map
    }
}

' ============ 配置层 ============
package "com.agentflow.config" {
    class AgentFlowAutoConfiguration
    class CoreBeanConfiguration
    class MemoryConfiguration
    class ReasoningConfiguration
    class OrchestrationConfiguration
    class DashScopeAutoConfiguration
    class OpenAIAutoConfiguration
    class OllamaAutoConfiguration
    class McpAutoConfiguration
    class RedisMemoryAutoConfiguration
    
    record AgentFlowProperties {
        + enabled: boolean
        + core: CoreProperties
        + memory: MemoryProperties
        + model: ModelProperties
        + reasoning: ReasoningProperties
    }
}

' ============ 关系 ============
AgentTemplate ..|> Agent
AgentTemplate --> ReasoningLoop : uses
AgentTemplate --> ModelProvider : uses
AgentTemplate --> Memory : uses
Agent --> AgentContext
Agent --> Message
Agent --> AgentResponse

AgentRegistry --> Agent : manages
AgentScanner --> AgentRegistry : populates
AgentScanner --> ToolRegistry : populates

OrchestratorFactory --> Orchestrator : creates
Orchestrator --> Agent : orchestrates
Orchestrator --> OrchestrationContext
Orchestrator --> Blackboard

ReasoningLoop --> ModelRouter : uses
ReasoningLoop --> ToolExecutor : uses
ReasoningLoop --> ReasoningResult : produces

ToolExecutor --> ToolRegistry : looks up
ToolExecutor --> ToolSecurityManager : uses
ToolDefinition --> ParameterDefinition

ModelRouter --> ModelProvider : delegates
ModelProvider --> ModelRequest
ModelProvider --> ModelResponse

ConversationMemory ..|> Memory
ConversationMemory --> MemoryStore : delegates
MemoryCompressor --> ModelRouter : uses

@enduml
```

---

## 2. Agent注册与初始化时序图

```plantuml
@startuml Agent Registration Sequence

actor "Spring Container" as Spring
participant "AgentAutoConfiguration" as AutoConfig
participant "AgentScanner\n(BeanPostProcessor)" as Scanner
participant "AgentRegistry" as Registry
participant "ToolRegistry" as ToolReg
participant "AgentTemplate\n(myAgent)" as Agent
participant "ReasoningLoop" as Loop
participant "ModelProvider" as Model

== Spring Boot 启动阶段 ==

Spring -> AutoConfig: 加载配置
AutoConfig -> Registry: 创建 InMemoryAgentRegistry
AutoConfig -> ToolReg: 创建 InMemoryToolRegistry
AutoConfig -> Scanner: 创建 AgentScanner(registry, toolRegistry)

== Bean 初始化阶段 ==

Spring -> Scanner: postProcessAfterInitialization(myAgent, "myAgent")
Scanner -> Scanner: 检测 @Agent 注解
Scanner -> Scanner: 验证 implements Agent
Scanner -> Registry: register(myAgent)
activate Registry
Registry -> Registry: 检查名称唯一性
Registry -> Registry: 更新 tagIndex
Registry -> Registry: 更新 roleIndex
Registry -> Scanner: OK
deactivate Registry

Scanner -> Agent: getTools()
activate Agent
Agent -> Agent: 扫描 @Tool 注解方法
Agent -> Agent: 构建 ToolDefinition 列表
Agent -> Scanner: List<ToolDefinition>
deactivate Agent

loop for each ToolDefinition
    Scanner -> ToolReg: register("myAgent", toolDef)
    activate ToolReg
    ToolReg -> Scanner: OK
    deactivate ToolReg
end

Scanner -> Spring: 返回Bean (可被AOP代理)

== Agent 首次调用时 ==

Spring -> Agent: receive(context, message)
activate Agent
Agent -> Agent: preProcess(context, message)
Agent -> Loop: execute(context, message, tools)
activate Loop
Loop -> Model: call(request)
Model -> Loop: ModelResponse
Loop -> Agent: ReasoningResult
deactivate Loop
Agent -> Agent: postProcess(context, result)
Agent -> Spring: AgentResponse
deactivate Agent

@enduml
```

---

## 3. Pipeline编排时序图

```plantuml
@startuml Pipeline Orchestration Sequence

actor "调用方" as Caller
participant "OrchestratorFactory" as Factory
participant "PipelineOrchestrator" as Pipeline
participant "AgentRegistry" as Registry
participant "Agent A (Researcher)" as AgentA
participant "Agent B (Analyst)" as AgentB
participant "Agent C (Writer)" as AgentC
participant "Blackboard" as Board

== 创建编排器 ==

Caller -> Factory: create(PipelineConfig)
Factory -> Registry: get("researcher")
Registry -> Factory: Agent A
Factory -> Registry: get("analyst") 
Registry -> Factory: Agent B
Factory -> Registry: get("writer")
Registry -> Factory: Agent C
Factory -> Pipeline: new PipelineOrchestrator([A, B, C], config)
Factory -> Caller: Orchestrator

== 执行编排 ==

Caller -> Pipeline: orchestrate(context)
activate Pipeline

Pipeline -> Board: post("Pipeline started")

== Step 1: Researcher ==

Pipeline -> AgentA: receive(contextA, inputMessage)
activate AgentA
AgentA -> AgentA: preProcess
AgentA -> AgentA: reasoningLoop.execute
AgentA -> AgentA: postProcess
AgentA -> Pipeline: AgentResponse("搜索结果: ...")
deactivate AgentA

Pipeline -> Pipeline: record AgentExecutionRecord
Pipeline -> Pipeline: currentMessage = response.content

== Step 2: Analyst ==

Pipeline -> AgentB: receive(contextB, currentMessage)
activate AgentB
AgentB -> AgentB: preProcess
AgentB -> AgentB: reasoningLoop.execute
AgentB -> AgentB: postProcess
AgentB -> Pipeline: AgentResponse("分析结果: ...")
deactivate AgentB

Pipeline -> Pipeline: record AgentExecutionRecord

== Step 3: Writer ==

Pipeline -> AgentC: receive(contextC, currentMessage)
activate AgentC
AgentC -> AgentC: preProcess
AgentC -> AgentC: reasoningLoop.execute
AgentC -> AgentC: postProcess
AgentC -> Pipeline: AgentResponse("最终报告: ...")
deactivate AgentC

Pipeline -> Pipeline: record AgentExecutionRecord

== 返回结果 ==

Pipeline -> Board: post("Pipeline completed")
Pipeline -> Pipeline: 聚合 TokenUsage
Pipeline -> Pipeline: status = COMPLETED
Pipeline -> Caller: OrchestrationResult

deactivate Pipeline

@enduml
```

---

## 4. MapReduce并行编排时序图

```plantuml
@startuml MapReduce Orchestration Sequence

actor "调用方" as Caller
participant "MapReduce\nOrchestrator" as MR
participant "Worker A\n(Search)" as WA
participant "Worker B\n(Search)" as WB
participant "Worker C\n(Search)" as WC
participant "Reducer\n(Summarizer)" as Reducer

Caller -> MR: orchestrate(context)
activate MR

== Map 阶段：并行分发 ==

MR -> WA: receiveAsync(task)
MR -> WB: receiveAsync(task)
MR -> WC: receiveAsync(task)
note right of MR: 三个Worker并行执行

activate WA
activate WB
activate WC

WA -> WA: 搜索处理...
WB -> WB: 搜索处理...
WC -> WC: 搜索处理...

WA -> MR: CompletableFuture<AgentResponse>
deactivate WA
WB -> MR: CompletableFuture<AgentResponse>
deactivate WB
WC -> MR: CompletableFuture<AgentResponse>
deactivate WC

MR -> MR: CompletableFuture.allOf(...).get(timeout)

== Reduce 阶段：汇总 ==

MR -> MR: buildReduceInput(task, mapResults)
note right of MR: 构造Reduce Prompt:\n原始任务 + 各Worker结果

MR -> Reducer: receive(reduceInput)
activate Reducer
Reducer -> Reducer: 综合分析和汇总
Reducer -> MR: AgentResponse("综合结论: ...")
deactivate Reducer

MR -> MR: 聚合所有 ExecutionRecord
MR -> MR: 计算 totalTokenUsage
MR -> MR: status = COMPLETED

MR -> Caller: OrchestrationResult
deactivate MR

@enduml
```

---

## 5. ReAct推理循环时序图

```plantuml
@startuml ReAct Reasoning Loop Sequence

participant "Agent" as Agent
participant "ReActReasoningLoop" as ReAct
participant "ModelRouter" as Router
participant "ModelProvider" as Model
participant "ToolExecutor" as ToolExec
participant "Tool" as Tool

Agent -> ReAct: execute(context, input, tools)
activate ReAct

ReAct -> ReAct: buildSystemPrompt(tools)
ReAct -> ReAct: messages = [systemPrompt, ...history]

== Iteration 1 ==

ReAct -> Router: route(ModelRequest)
Router -> Model: call(request)
Model -> Router: ModelResponse
Router -> ReAct: response {content: "Thought: need to search\nAction: web_search\n..."}

ReAct -> ReAct: parseReActResponse(content)
ReAct -> ReAct: step = ReasoningStep.thought("need to search")
ReAct -> ReAct: find toolCalls
note right of ReAct: toolCalls = [web_search(query="AI trends")]

ReAct -> ToolExec: execute(toolCall, tools)
activate ToolExec
ToolExec -> ToolExec: 解析参数
ToolExec -> Tool: invoke
Tool -> ToolExec: "搜索结果: ..."
ToolExec -> ReAct: "搜索结果: ..."
deactivate ToolExec

ReAct -> ReAct: step = ReasoningStep.observation
ReAct -> ReAct: messages += toolResult

== Iteration 2 ==

ReAct -> Router: route(ModelRequest) [含tool result]
Router -> Model: call(request)
Model -> Router: ModelResponse
Router -> ReAct: response {content: "Final Answer: AI trends..."}

ReAct -> ReAct: parseReActResponse(content)
ReAct -> ReAct: 无 toolCalls → 最终答案

ReAct -> ReAct: step = ReasoningStep.finalAnswer
ReAct -> Agent: ReasoningResult.success(steps, answer, usage)

deactivate ReAct

@enduml
```

---

## 6. Supervisor模式时序图

```plantuml
@startuml Supervisor Orchestration Sequence

participant "Supervisor\nOrchestrator" as SO
participant "Supervisor\nAgent" as Sup
participant "Worker A\n(Coder)" as WA
participant "Worker B\n(Tester)" as WB
participant "Worker C\n(Reviewer)" as WC

SO -> SO: orchestrate(context)
activate SO

loop iteration 1..maxIterations

    == 分析状态 ==
    
    SO -> Sup: receive(prompt {
        task + history + available workers
    })
    activate Sup
    Sup -> Sup: 分析当前进度
    Sup -> SO: AgentResponse {
        action: "DELEGATE",
        assignee: "Coder",
        subtask: "编写用户认证模块"
    }
    deactivate Sup
    
    == 执行任务 ==
    
    SO -> WA: receive(subtask)
    activate WA
    WA -> WA: 编码实现
    WA -> SO: AgentResponse("代码完成: AuthService.java")
    deactivate WA
    
    == 反馈结果 ==
    
    SO -> SO: task = "Worker Coder 完成... 请决定下一步"
    
    == 下一轮 ==
    
    SO -> Sup: receive(updated task + history)
    activate Sup
    Sup -> Sup: 评估结果
    Sup -> SO: AgentResponse {
        action: "DELEGATE", 
        assignee: "Tester",
        subtask: "为AuthService编写测试"
    }
    deactivate Sup
    
    SO -> WB: receive(subtask)
    activate WB
    WB -> WB: 编写和运行测试
    WB -> SO: AgentResponse("测试通过，覆盖率85%")
    deactivate WB
    
    == 反馈 ==
    
    SO -> Sup: receive(updated task + history)
    activate Sup
    Sup -> Sup: 评估所有结果
    Sup -> SO: AgentResponse {
        action: "FINISH",
        content: "所有模块完成，测试通过。\n最终报告: ..."
    }
    deactivate Sup
    
    SO -> SO: 检测到 FINISH action → 结束
end

SO -> SO: status = COMPLETED
deactivate SO

@enduml
```

---

## 7. 模型降级时序图

```plantuml
@startuml Model Fallback Sequence

participant "Agent" as A
participant "ModelRouter" as Router
participant "DashScope\n(qwen-plus)" as DS
participant "DashScope\n(qwen-turbo)" as Turbo
participant "OpenAI\n(gpt-4o-mini)" as GPT

A -> Router: route(modelRequest {model: "qwen-plus"})
activate Router

Router -> Router: findProviders("qwen-plus")
Router -> Router: candidates = [DashScope:qwen-plus]

Router -> DS: call(request)
activate DS
DS -> DS: RateLimitException!
DS -> Router: RateLimitException
deactivate DS

Router -> Router: 检测限流，尝试下一个Provider
note right of Router: fallbackEnabled = true

Router -> Router: findProviders("qwen-turbo") [备选]
Router -> Turbo: call(request)
activate Turbo
Turbo -> Turbo: 处理中...
Turbo -> Router: ModelResponse(success)
deactivate Turbo

Router -> A: ModelResponse {content: "...", model: "qwen-turbo"}
deactivate Router

note over A, GPT: 如果所有模型都失败，\nRouter会尝试fallbackModels配置中的模型链

@enduml
```

---

## 8. 组件依赖关系图

```plantuml
@startuml Component Dependency Graph

skinparam componentStyle rectangle

[AgentFlow Core] as Core
[Agent Registry] as Registry
[Tool Registry] as ToolReg
[Agent Scanner] as Scanner

[Orchestration Engine] as Orch
[Pipeline] as Pipe
[MapReduce] as MR
[Router] as Route
[Supervisor] as Sup
[Collaborative] as Collab

[Reasoning Engine] as Reasoning
[ReAct] as ReAct
[PlanExecute] as PE
[DirectCall] as DC

[Memory System] as Memory
[Conversation Memory] as ConvMem
[Blackboard] as Board
[Memory Store] as Store

[Model Adapter] as ModelLayer
[DashScope Provider] as DS
[OpenAI Provider] as OAI
[Ollama Provider] as Ollama
[Model Router] as Router2

[Tool Layer] as ToolLayer
[Tool Executor] as Executor
[MCP Provider] as MCP
[Security Manager] as Sec

[Spring Boot AutoConfig] as Spring

Spring --> Core
Core --> Registry
Core --> ToolReg
Core --> Scanner

Orch --> Registry
Orch --> Board
Pipe -[hidden]-> MR
MR -[hidden]-> Route

Reasoning --> ModelLayer
Reasoning --> ToolLayer

Core --> Memory
Core --> Reasoning
Core --> Orch

ModelLayer --> DS
ModelLayer --> OAI
ModelLayer --> Ollama

Memory --> ConvMem
Memory --> Board
Memory --> Store

ToolLayer --> Executor
ToolLayer --> MCP
ToolLayer --> Sec

@enduml
```

---

## 9. 包依赖图

```plantuml
@startuml Package Dependency

skinparam packageStyle rectangle

package "agentflow-core" {
    [core] as core
    [annotation] as anno
    [context] as ctx
    [message] as msg
    [event] as event
    [registry] as reg
}

package "agentflow-orchestration" {
    [orchestration] as orch
    [pipeline] as pipe
    [mapreduce] as mr
    [router] as route
    [supervisor] as sup
    [collaborative] as collab
}

package "agentflow-reasoning" {
    [reasoning] as rsn
    [react] as react
    [planexecute] as pe
    [prompt] as prompt
}

package "agentflow-memory" {
    [memory] as mem
    [blackboard] as bb
    [store] as store
    [compressor] as comp
}

package "agentflow-model" {
    [model] as mdl
    [provider] as prov
    [router] as mdr
    [ratelimit] as rl
    [cache] as cache
    [retry] as retry
}

package "agentflow-tool" {
    [tool] as tl
    [executor] as exec
    [security] as sec
    [mcp] as mcp
}

package "agentflow-config" {
    [config] as cfg
    [autoconfig] as auto
}

anno --> core
ctx --> core
msg --> core
reg --> core

orch --> core
pipe --> orch
mr --> orch
route --> orch
sup --> orch
collab --> orch

rsn --> core
react --> rsn
pe --> rsn
prompt --> rsn

mem --> core
bb --> mem
store --> mem
comp --> mem

mdl --> core
prov --> mdl
mdr --> mdl
rl --> mdl
cache --> mdl
retry --> mdl

tl --> core
exec --> tl
sec --> tl
mcp --> tl

cfg --> core
cfg --> orch
cfg --> rsn
cfg --> mem
cfg --> mdl
cfg --> tl

@enduml
```

---

## 文档索引

| 文件 | 内容 |
|------|------|
| `00-overview.md` | 项目总览设计文档 |
| `01-core-module.md` | 核心模块详细设计 |
| `02-orchestration-engine.md` | 编排引擎详细设计 |
| `03-memory-system.md` | 记忆系统详细设计 |
| `04-reasoning-engine.md` | 推理引擎详细设计 |
| `05-model-adapter.md` | 模型适配层详细设计 |
| `06-tool-layer.md` | 工具层与MCP集成 |
| `07-spring-integration.md` | Spring集成与自动配置 |
| `08-diagrams.md` | 类图与时序图（本文件） |
