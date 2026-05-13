# AgentFlow 项目文档

> **轻量级多Agent编排框架 for Java**
>
> 版本: 1.0.0-SNAPSHOT | 日期: 2026-05-13 | 状态: 开发中

---

## 目录

1. [项目概述](#1-项目概述)
2. [技术栈与依赖](#2-技术栈与依赖)
3. [项目结构](#3-项目结构)
4. [核心架构](#4-核心架构)
5. [核心模块详解](#5-核心模块详解)
   - 5.1 [核心模块 (core)](#51-核心模块-core)
   - 5.2 [编排引擎 (orchestration)](#52-编排引擎-orchestration)
   - 5.3 [推理引擎 (reasoning)](#53-推理引擎-reasoning)
   - 5.4 [记忆系统 (memory)](#54-记忆系统-memory)
   - 5.5 [模型适配层 (model)](#55-模型适配层-model)
   - 5.6 [工具层 (tool)](#56-工具层-tool)
   - 5.7 [Spring集成 (config)](#57-spring集成-config)
6. [快速开始](#6-快速开始)
7. [配置说明](#7-配置说明)
8. [SPI扩展点](#8-spi扩展点)
9. [设计文档索引](#9-设计文档索引)

---

## 1. 项目概述

### 1.1 项目定位

AgentFlow 是一个**轻量级、可扩展的Java多Agent编排框架**，基于Spring Boot 3.x生态构建。开发者通过声明式注解和接口即可快速构建多Agent应用，无需关心底层编排细节。

### 1.2 核心特性

| 特性 | 说明 |
|------|------|
| **轻量级** | 单模块库，核心依赖最小化 |
| **声明式** | `@Agent`、`@Tool`、`@Orchestrate`注解驱动，Spring原生风格 |
| **5种编排模式** | Pipeline、MapReduce、Router、Supervisor、Collaborative |
| **3种推理范式** | ReAct（默认）、Plan-Execute、DirectCall |
| **模型无关** | 统一抽象支持DashScope、OpenAI、Ollama等多种模型 |
| **MCP协议** | 原生支持Model Context Protocol，可接入外部工具服务 |
| **SPI可扩展** | 自定义编排策略、推理范式、记忆后端、模型Provider |
| **Spring集成** | 深度整合Spring Boot 3.x + Spring AI生态 |

### 1.3 设计目标

| 维度 | 目标 |
|------|------|
| 轻量级 | 核心依赖 < 10个，包大小 < 500KB |
| 声明式 | 注解+接口驱动，零XML配置 |
| 可扩展 | SPI机制支持自定义编排策略、推理范式、记忆后端 |
| 模型无关 | 统一抽象同时支持云端API和本地模型 |
| 范式灵活 | ReAct为默认范式，支持自定义推理循环 |
| 线程安全 | 核心组件全线程安全 |

---

## 2. 技术栈与依赖

### 2.1 核心技术

```
Java 17+                 基础语言
Spring Boot 3.4.5        应用框架
Spring AI 1.0.0-M6       模型调用抽象层
Spring AI Alibaba 1.0.0-M6.1  通义系列集成
MCP SDK 0.16.0            Model Context Protocol
Reactor Core             响应式编程支持
Caffeine                 高性能缓存
Micrometer               指标采集
```

### 2.2 可选依赖

| 依赖 | 用途 | 必要性 |
|------|------|--------|
| spring-ai-openai-starter | OpenAI模型接入 | 可选 |
| spring-ai-ollama-starter | Ollama本地模型 | 可选 |
| spring-boot-starter-data-redis | Redis记忆存储 | 可选 |
| spring-boot-starter-actuator | 健康检查/指标 | 可选 |

### 2.3 Maven坐标

```xml
<dependency>
    <groupId>com.agentflow</groupId>
    <artifactId>agentflow-core</artifactId>
    <version>1.0.0-SNAPSHOT</version>
</dependency>
```

---

## 3. 项目结构

### 3.1 目录总览

```
agentflow/
├── pom.xml                              # Maven构建配置
├── agentflow-design/                    # 设计文档目录
│   ├── 00-overview.md                   # 项目概述与设计目标
│   ├── 01-core-module.md                # 核心模块详细设计
│   ├── 02-orchestration-engine.md       # 编排引擎详细设计
│   ├── 03-memory-system.md             # 记忆系统详细设计
│   ├── 04-reasoning-engine.md          # 推理引擎详细设计
│   ├── 05-model-adapter.md             # 模型适配层详细设计
│   ├── 06-tool-layer.md                # 工具层与MCP集成设计
│   ├── 07-spring-integration.md        # Spring集成与自动配置设计
│   ├── 08-diagrams.md                  # 类图与时序图(PlantUML)
│   └── 09-project-documentation.md     # 项目综合文档(本文件)
└── src/main/java/com/agentflow/
    ├── core/                            # 核心模块
    │   ├── Agent.java                   # Agent核心接口
    │   ├── AgentMetadata.java           # Agent元数据(record)
    │   ├── AgentTemplate.java           # Agent模板抽象类
    │   ├── ToolDefinition.java          # 工具定义
    │   ├── ParameterDefinition.java     # 参数定义(record)
    │   ├── ParameterType.java           # 参数类型枚举
    │   ├── MethodHandle.java            # 方法句柄(函数式接口)
    │   ├── annotation/                  # 注解定义
    │   │   ├── Agent.java               # @Agent注解
    │   │   ├── Tool.java                # @Tool注解
    │   │   ├── Param.java               # @Param注解
    │   │   ├── Orchestrate.java         # @Orchestrate注解
    │   │   ├── AgentRole.java           # Agent角色枚举
    │   │   ├── ReasoningMode.java       # 推理模式枚举
    │   │   ├── OrchestrationMode.java   # 编排模式枚举
    │   │   └── ToolErrorStrategy.java   # 工具错误策略枚举
    │   ├── context/
    │   │   └── AgentContext.java        # Agent执行上下文
    │   ├── message/
    │   │   ├── Message.java             # 消息模型
    │   │   ├── AgentResponse.java       # Agent响应模型
    │   │   ├── ToolCall.java            # 工具调用记录
    │   │   ├── ToolResult.java          # 工具结果记录
    │   │   └── TokenUsage.java          # Token用量记录
    │   ├── event/
    │   │   └── AgentEvent.java          # Agent事件
    │   ├── registry/
    │   │   ├── AgentRegistry.java       # Agent注册中心接口
    │   │   ├── InMemoryAgentRegistry.java  # 内存Agent注册中心
    │   │   ├── AgentScanner.java        # Agent扫描器(BeanPostProcessor)
    │   │   ├── ToolRegistry.java        # 工具注册中心接口
    │   │   └── InMemoryToolRegistry.java   # 内存工具注册中心
    │   └── exception/                   # 异常体系
    │       ├── AgentFlowException.java
    │       ├── AgentDefinitionException.java
    │       ├── AgentNotFoundException.java
    │       ├── AgentExecutionException.java
    │       ├── AgentTimeoutException.java
    │       ├── ToolExecutionException.java
    │       ├── OrchestrationException.java
    │       ├── MaxIterationException.java
    │       ├── ModelException.java
    │       ├── ModelNotFoundException.java
    │       └── ConfigurationException.java
    ├── orchestration/                   # 编排引擎
    │   ├── Orchestrator.java            # 编排器接口
    │   ├── OrchestratorFactory.java     # 编排器工厂
    │   ├── OrchestrationConfig.java     # 编排配置
    │   ├── OrchestrationContext.java    # 编排上下文
    │   ├── OrchestrationResult.java     # 编排结果
    │   ├── OrchestrationStatus.java     # 编排状态枚举
    │   ├── PipelineOrchestrator.java    # 顺序流水线编排
    │   ├── MapReduceOrchestrator.java   # 并行Map-Reduce编排
    │   ├── RouterOrchestrator.java      # 路由编排
    │   ├── SupervisorOrchestrator.java  # 分层监督编排
    │   └── CollaborativeOrchestrator.java # 对话协作编排
    ├── reasoning/                       # 推理引擎
    │   ├── ReasoningLoop.java           # 推理循环接口
    │   ├── ReasoningStep.java           # 推理步骤记录
    │   ├── ReasoningResult.java         # 推理结果
    │   ├── ReActReasoningLoop.java      # ReAct推理实现
    │   ├── direct/
    │   │   └── DirectCallReasoningLoop.java  # 直接调用推理
    │   └── planexecute/
    │       └── PlanExecuteReasoningLoop.java # Plan-Execute推理
    ├── memory/                          # 记忆系统
    │   ├── Memory.java                  # 记忆接口
    │   ├── ConversationMemory.java      # 对话记忆实现
    │   ├── Blackboard.java              # 黑板接口
    │   ├── InMemoryBlackboard.java      # 内存黑板实现
    │   ├── Subscription.java            # 订阅记录
    │   ├── TokenCounter.java            # Token计数器
    │   └── store/
    │       ├── MemoryStore.java         # 记忆存储接口
    │       ├── MemoryStoreType.java     # 存储类型枚举
    │       └── InMemoryMemoryStore.java # 内存存储实现
    ├── model/                           # 模型适配层
    │   ├── ModelProvider.java           # 模型Provider接口
    │   ├── ModelRequest.java            # 模型请求
    │   ├── ModelResponse.java           # 模型响应
    │   ├── ModelRouter.java             # 模型路由器
    │   └── provider/
    │       └── SpringAIModelProvider.java  # Spring AI通用适配
    ├── tool/                            # 工具层
    │   ├── ToolExecutor.java            # 工具执行器
    │   ├── ToolSecurityManager.java     # 工具安全管理
    │   └── mcp/
    │       ├── MCPConnection.java       # MCP连接
    │       └── MCPToolProvider.java     # MCP工具Provider
    └── config/                          # Spring集成配置
        ├── AgentFlowAutoConfiguration.java  # 自动配置
        └── AgentFlowProperties.java    # 配置属性
```

### 3.2 包依赖关系

```
config ──────► core, orchestration, reasoning, memory, model, tool
orchestration ► core, memory(Blackboard)
reasoning ───► model, tool
memory ──────► core
model ───────► core
tool ────────► core, memory
core ────────► (无外部依赖，仅Spring + SLF4J)
```

---

## 4. 核心架构

### 4.1 分层架构

```
┌─────────────────────────────────────────────────────┐
│                Developer API Layer                    │
│   @Agent  @Tool  @Orchestrate  AgentTemplate         │
├─────────────────────────────────────────────────────┤
│              Orchestration Engine                     │
│  Pipeline │ MapReduce │ Router │ Supervisor │ Collab. │
├─────────────────────────────────────────────────────┤
│              Reasoning Engine                         │
│  ReAct Loop │ Plan-Execute │ DirectCall │ Custom SPI │
├──────────────────┬──────────────────────────────────┤
│  Memory System   │   Model Adapter Layer             │
│  Conversation    │   Cloud API │ Local Model         │
│  Blackboard      │   DashScope │ Ollama │ OpenAI     │
├──────────────────┴──────────────────────────────────┤
│           Tool / Function Calling Layer               │
│  @Tool Local │ MCP Protocol │ RAG / Vector           │
└─────────────────────────────────────────────────────┘
```

### 4.2 核心数据流

```
User Input → Orchestrator (选择编排策略)
                │
     ┌──────────┼──────────┐
     ▼          ▼          ▼
  Agent A    Agent B    Agent C (多Agent协同)
     │          │          │
     ▼          ▼          ▼
  Reasoning Loop (每个Agent内部执行推理循环)
     │
     ▼
  Tool Calling (工具调用)
     │
     ▼
  Model Adapter (模型访问: DashScope/OpenAI/Ollama)
     │
     ▼
  Memory / Blackboard (共享记忆黑板)
```

---

## 5. 核心模块详解

### 5.1 核心模块 (core)

核心模块是框架基石，零外部依赖（仅Spring Core + SLF4J），负责Agent生命周期管理和基础抽象。

#### 5.1.1 注解体系

| 注解 | 作用 | Target |
|------|------|--------|
| `@Agent` | 标记Agent类，定义名称、描述、推理模式、模型、标签、角色 | TYPE |
| `@Tool` | 标记工具方法，定义名称、描述、错误策略、超时 | METHOD |
| `@Param` | 标记工具参数，定义名称、描述、必填、默认值 | PARAMETER |
| `@Orchestrate` | 标记编排入口，定义编排模式、Agent列表 | METHOD/TYPE |

##### @Agent 注解参数

```java
@Agent(
    name = "researcher",           // Agent唯一标识（必填）
    description = "搜索和收集信息",  // 描述（路由决策用）
    reasoningMode = ReasoningMode.REACT,  // 推理范式
    model = "qwen-plus",          // 使用的模型
    tags = {"search"},            // 能力标签（路由匹配）
    role = AgentRole.WORKER,      // 编排角色
    enabled = true,               // 是否启用
    order = 0,                    // 初始化优先级
    maxConcurrency = 10           // 最大并发数
)
```

**AgentRole 枚举值：**
- `WORKER` — 执行Agent，被动接收任务
- `ROUTER` — 路由Agent，决定任务分发
- `SUPERVISOR` — 主管Agent，协调多个Worker
- `OBSERVER` — 观察Agent，只读不写（监控用）

**ReasoningMode 枚举值：**
- `REACT` — Thought → Action → Observation 循环
- `PLAN_EXECUTE` — Plan → Execute → Replan 循环
- `DIRECT` — 直接调用LLM（无推理循环）
- `CUSTOM` — 自定义推理循环

#### 5.1.2 核心接口

```java
public interface Agent {
    AgentMetadata getMetadata();
    AgentResponse receive(AgentContext context, Message message);
    List<ToolDefinition> getTools();
    default void onInit(AgentContext context) {}
    default void onDestroy(AgentContext context) {}
}
```

**AgentTemplate** — 推荐继承的模板类：
- `preProcess()` — 消息预处理钩子
- `postProcess()` — 推理结果后处理钩子
- `handleError()` — 异常处理钩子
- 自动扫描 `@Tool` 注解方法构建工具列表

#### 5.1.3 注册与发现

通过 `BeanPostProcessor` 机制自动扫描：
1. Spring扫描 `@Component` Bean
2. 检测 `@Agent` 注解 → 封装 AgentDefinition
3. 检测 `@Tool` 注解 → 封装 ToolDefinition
4. 注册到 `AgentRegistry` / `ToolRegistry`

#### 5.1.4 异常体系

```
AgentFlowException (RuntimeException)
├── AgentDefinitionException      Agent定义错误
├── AgentNotFoundException        未找到Agent
├── AgentExecutionException       Agent执行异常
│   └── AgentTimeoutException     执行超时
├── ToolExecutionException        工具执行异常
├── OrchestrationException        编排异常
│   └── MaxIterationException     超过最大迭代
├── ModelException                模型调用异常
│   └── ModelNotFoundException    模型未找到
└── ConfigurationException        配置错误
```

---

### 5.2 编排引擎 (orchestration)

提供5种内置编排模式 + SPI自定义扩展。

| 编排模式 | 类 | 场景 | 核心逻辑 |
|----------|-----|------|----------|
| **Pipeline** | `PipelineOrchestrator` | 文档处理流水线 | Agent按序执行，前输出为后输入 |
| **MapReduce** | `MapReduceOrchestrator` | 多角度分析 | Worker并行处理 → Reducer汇总 |
| **Router** | `RouterOrchestrator` | 意图分发 | 路由Agent决策 → 目标Agent执行 |
| **Supervisor** | `SupervisorOrchestrator` | 复杂项目管理 | Supervisor分配任务 → Worker执行 → 反馈迭代 |
| **Collaborative** | `CollaborativeOrchestrator` | 多角色讨论 | Agent通过Blackboard对话协商 |

#### Pipeline编排流程

```
输入 → [Agent A] → [Agent B] → [Agent C] → 结果
       前输出=后输入    前输出=后输入
```

#### MapReduce编排流程

```
              ┌── [Worker A] ──┐
输入 ────────┼── [Worker B] ──┼── [Reducer] → 结果
              └── [Worker C] ──┘
              (三Worker并行执行)
```

#### Supervisor编排流程

```
              ┌── [Worker A] ──┐
[Supervisor] ─┼── [Worker B] ──┼── [Supervisor] → 结果
              └── [Worker C] ──┘
       ↑_____Supervisor可多次迭代调度______|
```

---

### 5.3 推理引擎 (reasoning)

提供3种内置推理范式，通过 `ReasoningMode` 选择。

#### ReAct（默认）

```
Thought → Action → Observation → (循环) → Final Answer
```

核心流程：
1. 构建 ReAct Prompt（System + Tools + History）
2. 调用 LLM → 解析 Thought/Action
3. 如有 Tool Call → 执行工具 → 将 Observation 反馈 LLM
4. 如无 Tool Call → 最终答案
5. 超过最大迭代 → 强制结束

支持3种输出格式：
- `XML_TAGS` — XML标签格式
- `MARKDOWN` — Markdown格式
- `NATIVE_FUNCTION_CALL` — 原生Function Calling（默认）

#### Plan-Execute

```
Create Plan → Execute Step → Evaluate → (Replan?) → Synthesize
```

适合需要规划的复杂任务。

#### DirectCall

最简单的模式，直接调用LLM，无推理循环。

---

### 5.4 记忆系统 (memory)

分为两个层面：

| 组件 | 作用域 | 特性 |
|------|--------|------|
| **ConversationMemory** | Per-Agent独立 | 对话历史、滑动窗口、摘要压缩、Token预算 |
| **Blackboard** | 跨Agent共享 | 消息发布/订阅、键值存储、版本追踪、TTL过期 |

#### ConversationMemory 特性

- **滑动窗口**: 默认保留N轮对话（20条），自动截断
- **摘要压缩**: 旧消息自动压缩为摘要，控制Token消耗
- **Token预算**: 自动估算Token数，超出预算自动裁剪
- **重要性评分**: 高重要性消息永不压缩（如工具调用结果、关键决策）

#### Blackboard 特性

- **全局读写**: 所有编排中Agent均可读写
- **发布/订阅**: Agent可订阅特定消息，实时通知
- **版本追踪**: 支持"时光旅行"回放
- **读取位置追踪**: 每个Agent独立追踪读取进度

#### 存储后端

| 后端 | 适用场景 |
|------|----------|
| `InMemoryMemoryStore` | 开发环境（默认） |
| `RedisMemoryStore` | 生产环境（可选，需spring-boot-starter-data-redis） |

---

### 5.5 模型适配层 (model)

#### ModelProvider SPI

```java
public interface ModelProvider {
    String getName();
    boolean supports(String modelName);
    ModelResponse call(ModelRequest request);
    ProviderHealth getHealth();
    int getPriority();
}
```

#### 已支持的Provider

| Provider | 模型前缀 | 条件激活 |
|----------|----------|----------|
| `SpringAIModelProvider` | 通用（默认） | ChatModel Bean存在 |
| DashScope | `qwen-` | DashScopeChatModel在classpath |
| OpenAI | `gpt-`、`o1-`、`o3-` | OpenAiChatModel在classpath |
| Ollama | `ollama:` | OllamaChatModel在classpath |

#### ModelRouter 特性

- **自动路由**: 根据modelName自动选择Provider
- **负载均衡**: PRIORITY / ROUND_ROBIN / LEAST_USED / RANDOM
- **降级**: 主模型失败自动切换fallback模型
- **重试**: 指数退避重试
- **限流**: Guava RateLimiter控制RPM/TPM

#### Token管理

- `TokenCounter`: 中英文Token数快速估算（中文~1.5 chars/token，英文~4 chars/token）
- `TokenUsage`: 记录input/output/total tokens，支持合并
- `TokenCostManager`: 根据模型定价估算费用

---

### 5.6 工具层 (tool)

#### 工具来源

| 来源 | 方式 |
|------|------|
| `@Tool` 注解方法 | Agent类中声明式定义 |
| **MCP Server** | 通过MCP协议接入外部工具服务 |
| OpenAPI文档 | 自动解析Swagger生成工具（规划中） |
| 存储过程 | 扫描数据库SP（规划中） |

#### MCP (Model Context Protocol) 集成

```
AgentFlow → ToolRegistry → MCPToolProvider → MCP Sync Client
                                                    │
                              ┌─────────────────────┼─────────────────────┐
                              ▼                     ▼                     ▼
                         MCP Server A          MCP Server B          MCP Server C
                        (文件系统服务)         (数据库服务)          (API网关服务)

                         通信协议: stdio / HTTP+SSE
```

MCP工具对Agent完全透明，使用方式与 `@Tool` 注解工具完全相同。

#### 工具安全层

- `PermissionChecker` SPI: 执行前权限检查（如文件系统访问限制）
- `ResultValidator` SPI: 执行后结果校验（如敏感信息泄露检测、结果大小限制）

---

### 5.7 Spring集成 (config)

#### 自动配置层次

```
AgentFlowAutoConfiguration (始终生效)
├── CoreBeanConfiguration → AgentRegistry、ToolRegistry、AgentScanner
├── MemoryConfiguration → ConversationMemory、Blackboard、MemoryStore
├── ReasoningConfiguration → ReActLoop、PlanExecuteLoop、DirectCallLoop
├── OrchestrationConfiguration → OrchestratorFactory

条件配置 (@ConditionalOnClass):
├── SpringAIIntegrationConfig → SpringAIModelProvider
├── DashScopeAutoConfiguration → DashScopeModelProvider
├── OpenAIAutoConfiguration → OpenAIModelProvider
├── OllamaAutoConfiguration → OllamaModelProvider
├── MCPAutoConfiguration → MCPToolProvider
└── RedisMemoryAutoConfiguration → RedisMemoryStore
```

#### 启动流程

```
1. 加载 AutoConfiguration.imports
2. 注册基础设施 Bean (AgentRegistry, ToolRegistry, ModelRouter, ToolExecutor, OrchestratorFactory)
3. BeanPostProcessor: 扫描@Agent → 注册Agent到Registry → 注册Tool到Registry
4. 连接MCP Servers → 注册MCP工具
5. 发布AgentFlowReady事件
6. 应用就绪，接受编排请求
```

---

## 6. 快速开始

### 6.1 环境要求

- JDK 17+
- Maven 3.6+
- MySQL 8.0+（本项目使用 food_delivery 数据库）

### 6.2 启动步骤

**1. 确保 MySQL 运行并创建数据库**

```sql
CREATE DATABASE IF NOT EXISTS food_delivery;
```

**2. 启动后端（Spring Boot）**

```bash
cd backend
./mvnw spring-boot:run      # Linux/Mac
.\mvnw.cmd spring-boot:run  # Windows
```

后端默认端口: **8081**

**3. 启动前端（Vue）**

```bash
cd frontend
npm install
npm run dev
```

前端默认端口: **3000**（Vite代理到后端8081）

**4. 访问系统**

打开浏览器访问: `http://localhost:3000`

### 6.3 默认配置

| 配置项 | 默认值 |
|--------|--------|
| 后端端口 | 8081 |
| 前端端口 | 3000 |
| 数据库地址 | localhost:3306 |
| 数据库名 | food_delivery |
| 数据库用户 | root |
| 数据库密码 | root |

---

## 7. 配置说明

### 7.1 application.yml

```yaml
agentflow:
  enabled: true

  model:
    default-model: qwen-turbo
    default-max-tokens: 4096
    default-temperature: 0.7
    max-retries: 3
    fallback-models: []

  memory:
    store: in-memory          # in-memory | redis
    max-messages: 100
    max-token-budget: 128000
    window-size: 20
    auto-compress: true
    compress-threshold: 50

  reasoning:
    default-mode: REACT       # REACT | PLAN_EXECUTE | DIRECT | CUSTOM
    react-max-iterations: 15
    plan-execute-max-steps: 20
    plan-execute-max-replans: 3

  tool:
    security-enabled: false
    default-allow: true
    default-timeout-ms: 30000
    max-concurrent-executions: 10

  orchestration:
    default-max-iterations: 10
    default-timeout-ms: 300000
```

### 7.2 MCP Server 配置

```yaml
agentflow:
  mcp-servers:
    - id: filesystem
      transport: sse
      url: http://localhost:8080/mcp/sse
```

---

## 8. SPI扩展点

| SPI接口 | 扩展方向 | 已有实现 |
|---------|---------|---------|
| `Orchestrator` | 自定义编排模式 | Pipeline, MapReduce, Router, Supervisor, Collaborative |
| `ReasoningLoop` | 自定义推理范式 | ReAct, Plan-Execute, DirectCall |
| `ModelProvider` | 接入新模型 | SpringAI, DashScope(规划), OpenAI(规划), Ollama(规划) |
| `Memory` | 自定义记忆后端 | ConversationMemory |
| `MemoryStore` | 自定义存储后端 | InMemory, Redis(规划) |
| `Blackboard` | 自定义共享黑板 | InMemoryBlackboard |
| `ToolDefinitionProvider` | 自定义工具来源 | @Tool注解, MCP |
| `PermissionChecker` | 工具权限检查 | - |
| `ResultValidator` | 工具结果校验 | SecretLeakageValidator(规划) |
| `ErrorHandler` | 编排错误处理 | DefaultErrorHandler |

---

## 9. 设计文档索引

完整设计文档位于 `agentflow-design/` 目录：

| 文件 | 内容 |
|------|------|
| `00-overview.md` | 项目概述与设计目标 |
| `01-core-module.md` | 核心模块详细设计（注解、Agent接口、注册发现、消息模型、事件系统） |
| `02-orchestration-engine.md` | 编排引擎详细设计（5种编排模式完整实现代码） |
| `03-memory-system.md` | 记忆系统详细设计（对话记忆、黑板、存储后端、Token预算） |
| `04-reasoning-engine.md` | 推理引擎详细设计（ReAct、Plan-Execute、DirectCall、Prompt模板） |
| `05-model-adapter.md` | 模型适配层详细设计（Provider SPI、ModelRouter、限流、缓存、降级） |
| `06-tool-layer.md` | 工具层与MCP集成设计（ToolExecutor、安全管理、MCP协议） |
| `07-spring-integration.md` | Spring集成与自动配置设计（自动配置、Starter、Actuator端点） |
| `08-diagrams.md` | PlantUML类图与时序图（核心类图、注册流程、编排流程、ReAct推理、模型降级） |
| `09-project-documentation.md` | 项目综合文档（本文件） |

---

> **项目名称**: AgentFlow | **版本**: 1.0.0-SNAPSHOT | **技术栈**: Java 17 + Spring Boot 3.4.5 + Vue 3
>
> 更多详情请参阅各模块设计文档。