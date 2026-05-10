# AgentFlow Spring集成与自动配置详细设计

> **模块**: `com.agentflow.config` — Spring Boot Auto-Configuration、Starter

---

## 1. 自动配置架构

```
┌──────────────────────────────────────────────────────────────┐
│                 Spring Auto-Configuration                      │
├──────────────────────────────────────────────────────────────┤
│                                                              │
│  agent-framework-core.jar                                     │
│  ┌──────────────────────────────────────────────────────┐    │
│  │  META-INF/spring/                                    │    │
│  │  ├── org.springframework.boot.autoconfigure.         │    │
│  │  │   AutoConfiguration.imports                       │    │
│  │  └── spring-configuration-metadata.json              │    │
│  └──────────────────────────────────────────────────────┘    │
│                                                              │
│  ┌──────────────────────────────────────────────────────┐    │
│  │              AgentFlowAutoConfiguration               │    │
│  │          (核心自动配置，始终生效)                      │    │
│  │  ┌──────────┐ ┌──────────┐ ┌──────────┐              │    │
│  │  │AgentReg. │ │ToolReg.  │ │AgentScan │              │    │
│  │  └──────────┘ └──────────┘ └──────────┘              │    │
│  └──────────────────────────────────────────────────────┘    │
│                                                              │
│  ┌──────────────────────────────────────────────────────┐    │
│  │           MemoryAutoConfiguration                     │    │
│  │  ┌──────────┐ ┌──────────┐                            │    │
│  │  │ConvMemory│ │Blackboard│                            │    │
│  │  └──────────┘ └──────────┘                            │    │
│  └──────────────────────────────────────────────────────┘    │
│                                                              │
│  ┌──────────────────────────────────────────────────────┐    │
│  │         ReasoningAutoConfiguration                    │    │
│  │  ┌──────────┐ ┌──────────┐ ┌──────────┐              │    │
│  │  │ReActLoop │ │PlanExec  │ │DirectCall│              │    │
│  │  └──────────┘ └──────────┘ └──────────┘              │    │
│  └──────────────────────────────────────────────────────┘    │
│                                                              │
│  ┌──────────────────────────────────────────────────────┐    │
│  │  @ConditionalOnClass 条件配置                          │    │
│  │  ┌──────────────┐ ┌──────────────┐ ┌──────────────┐  │    │
│  │  │DashScopeAutoC│ │OpenAIAutoConf│ │OllamaAutoConf│  │    │
│  │  └──────────────┘ └──────────────┘ └──────────────┘  │    │
│  │  ┌──────────────┐ ┌──────────────┐                   │    │
│  │  │MCPAutoConfig │ │RedisMemoryAut│                   │    │
│  │  └──────────────┘ └──────────────┘                   │    │
│  └──────────────────────────────────────────────────────┘    │
│                                                              │
└──────────────────────────────────────────────────────────────┘
```

---

## 2. 核心自动配置

### 2.1 `AgentFlowAutoConfiguration`

```java
package com.agentflow.config;

@AutoConfiguration
@EnableConfigurationProperties(AgentFlowProperties.class)
@Import({
    CoreBeanConfiguration.class,
    MemoryConfiguration.class,
    ReasoningConfiguration.class,
    OrchestrationConfiguration.class
})
public class AgentFlowAutoConfiguration {
    // 聚合入口
}
```

### 2.2 `CoreBeanConfiguration`

```java
@Configuration(proxyBeanMethods = false)
public class CoreBeanConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public AgentRegistry agentRegistry() {
        return new InMemoryAgentRegistry();
    }

    @Bean
    @ConditionalOnMissingBean
    public ToolRegistry toolRegistry() {
        return new InMemoryToolRegistry();
    }

    @Bean
    public AgentScanner agentScanner(AgentRegistry agentRegistry, ToolRegistry toolRegistry) {
        return new AgentScanner(agentRegistry, toolRegistry);
    }

    @Bean
    @ConditionalOnMissingBean
    public ToolExecutor toolExecutor(ToolRegistry toolRegistry, ToolSecurityManager securityManager) {
        return new ToolExecutor(toolRegistry, Executors.newVirtualThreadPerTaskExecutor(), 
            securityManager, new SimpleMeterRegistry());
    }

    @Bean
    @ConditionalOnMissingBean
    public ToolSecurityManager toolSecurityManager(List<PermissionChecker> checkers,
                                                     List<ResultValidator> validators) {
        return new ToolSecurityManager(checkers, validators);
    }

    @Bean
    public SecretLeakageValidator secretLeakageValidator() {
        return new SecretLeakageValidator();
    }

    @Bean
    public ResultSizeValidator resultSizeValidator() {
        return new ResultSizeValidator();
    }

    @Bean
    @ConditionalOnMissingBean
    public ModelRouter modelRouter(List<ModelProvider> providers, AgentFlowProperties properties) {
        return new ModelRouter(providers, ModelRouter.ModelRouterConfig.builder()
            .loadBalanceStrategy(properties.getModel().getLoadBalanceStrategy())
            .fallbackEnabled(properties.getModel().isFallbackEnabled())
            .fallbackModels(properties.getModel().getFallbackModels())
            .build());
    }

    @Bean
    @ConditionalOnMissingBean
    public OrchestratorFactory orchestratorFactory(AgentRegistry agentRegistry) {
        return new OrchestratorFactory(agentRegistry);
    }

    @Bean
    @ConditionalOnMissingBean
    public TokenCounter tokenCounter() {
        return new TokenCounter();
    }

    @Bean
    @ConditionalOnMissingBean
    public TokenBudgetManager tokenBudgetManager(TokenCounter tokenCounter) {
        return new TokenBudgetManager(tokenCounter);
    }
}
```

### 2.3 `MemoryConfiguration`

```java
@Configuration(proxyBeanMethods = false)
public class MemoryConfiguration {

    @Bean
    @ConditionalOnMissingBean(MemoryStore.class)
    public MemoryStore memoryStore(AgentFlowProperties properties) {
        return switch (properties.getMemory().getStoreType()) {
            case IN_MEMORY -> new InMemoryMemoryStore();
            case REDIS -> throw new ConfigurationException(
                "Redis store requires spring-boot-starter-data-redis on classpath");
            case JDBC -> throw new ConfigurationException(
                "JDBC store requires spring-boot-starter-jdbc on classpath");
        };
    }

    @Bean
    @ConditionalOnMissingBean
    public ConversationMemoryConfig conversationMemoryConfig(AgentFlowProperties properties) {
        MemoryProperties mem = properties.getMemory();
        return new ConversationMemoryConfig(
            mem.getMaxMessages(),
            mem.getMaxTokenBudget(),
            mem.getWindowSize(),
            mem.isAutoCompress(),
            mem.getCompressThreshold(),
            2048,  // summaryMaxTokens
            "",    // systemPrompt
            0.8    // importanceThreshold
        );
    }

    @Bean
    @ConditionalOnMissingBean
    @Scope("prototype")  // 每次编排新实例
    public ConversationMemory conversationMemory(MemoryStore store, 
                                                   ConversationMemoryConfig config) {
        return new ConversationMemory(store, config);
    }

    @Bean
    @ConditionalOnMissingBean
    @Scope("prototype")
    public Blackboard blackboard() {
        return new InMemoryBlackboard();
    }

    @Bean
    @ConditionalOnMissingBean
    public MemoryCompressor memoryCompressor(ModelRouter modelRouter) {
        return new MemoryCompressor(modelRouter);
    }
}
```

### 2.4 `ReasoningConfiguration`

```java
@Configuration(proxyBeanMethods = false)
public class ReasoningConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public ReActReasoningLoop.ReActConfig reActConfig(AgentFlowProperties properties) {
        return ReActReasoningLoop.ReActConfig.builder()
            .maxIterations(properties.getReasoning().getMaxIterations())
            .stepTimeoutMillis(properties.getReasoning().getStepTimeout().toMillis())
            .allowParallelTools(properties.getReasoning().isAllowParallelTools())
            .format(properties.getReasoning().getReActFormat())
            .build();
    }

    @Bean
    public ReActReasoningLoop reActReasoningLoop(ModelRouter modelRouter, 
                                                   ToolExecutor toolExecutor,
                                                   ReActReasoningLoop.ReActConfig config) {
        return new ReActReasoningLoop(modelRouter, toolExecutor, 
            new PromptTemplateEngine(), config);
    }

    @Bean
    @ConditionalOnProperty(name = "agentflow.reasoning.plan-execute.enabled", 
                           havingValue = "true", matchIfMissing = false)
    public PlanExecuteReasoningLoop planExecuteReasoningLoop(ModelRouter modelRouter,
                                                               ToolExecutor toolExecutor) {
        return new PlanExecuteReasoningLoop(modelRouter, toolExecutor,
            PlanExecuteReasoningLoop.PlanExecuteConfig.defaults());
    }

    @Bean
    public DirectCallReasoningLoop directCallReasoningLoop(ModelRouter modelRouter) {
        return new DirectCallReasoningLoop(modelRouter);
    }

    @Bean
    @ConditionalOnMissingBean
    public PromptTemplateEngine promptTemplateEngine() {
        return new PromptTemplateEngine();
    }

    @Bean
    public FewShotManager fewShotManager() {
        return new FewShotManager();
    }

    @Bean
    @ConditionalOnMissingBean
    public ReasoningMetrics reasoningMetrics(MeterRegistry meterRegistry) {
        return new ReasoningMetrics(meterRegistry);
    }

    @Bean
    @ConditionalOnMissingBean
    public ReasoningTracer reasoningTracer() {
        return new ReasoningTracer();
    }
}
```

### 2.5 `OrchestrationConfiguration`

```java
@Configuration(proxyBeanMethods = false)
public class OrchestrationConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public ModelRetryManager modelRetryManager() {
        return new ModelRetryManager();
    }

    @Bean
    @ConditionalOnMissingBean
    public ModelRateLimiter modelRateLimiter(AgentFlowProperties properties) {
        ModelRateLimiter limiter = new ModelRateLimiter();
        properties.getModel().getRateLimits().forEach((model, limit) -> {
            limiter.configure(new ModelRateLimiter.ModelRateLimit(
                model, limit.getRpm(), limit.getTpm(), limit.getMaxConcurrent()));
        });
        return limiter;
    }

    @Bean
    @ConditionalOnMissingBean
    public ModelResponseCache modelResponseCache() {
        return new ModelResponseCache();
    }

    @Bean
    @ConditionalOnMissingBean
    public TokenCostManager tokenCostManager() {
        return new TokenCostManager();
    }

    @Bean
    @ConditionalOnMissingBean
    public DefaultErrorHandler defaultErrorHandler() {
        return new DefaultErrorHandler();
    }
}
```

---

## 3. 条件自动配置

### 3.1 DashScope自动配置

```java
@AutoConfiguration
@ConditionalOnClass(DashScopeChatModel.class)
@EnableConfigurationProperties(AgentFlowProperties.class)
public class DashScopeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(name = "agentflow.model.providers.dashscope.enabled", 
                           havingValue = "true", matchIfMissing = true)
    public DashScopeModelProvider dashScopeModelProvider(DashScopeChatModel chatModel,
                                                          ObjectMapper objectMapper) {
        return new DashScopeModelProvider(chatModel, objectMapper);
    }
}
```

### 3.2 OpenAI自动配置

```java
@AutoConfiguration
@ConditionalOnClass(OpenAiChatModel.class)
@EnableConfigurationProperties(AgentFlowProperties.class)
public class OpenAIAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(name = "agentflow.model.providers.openai.enabled", 
                           havingValue = "true", matchIfMissing = true)
    public OpenAIModelProvider openAIModelProvider(OpenAiChatModel chatModel) {
        return new OpenAIModelProvider(chatModel);
    }
}
```

### 3.3 Ollama自动配置

```java
@AutoConfiguration
@ConditionalOnClass(OllamaChatModel.class)
@EnableConfigurationProperties(AgentFlowProperties.class)
public class OllamaAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(name = "agentflow.model.providers.ollama.enabled", 
                           havingValue = "true", matchIfMissing = true)
    public OllamaModelProvider ollamaModelProvider(OllamaChatModel chatModel, 
                                                     OllamaApi ollamaApi) {
        return new OllamaModelProvider(chatModel, ollamaApi);
    }
}
```

### 3.4 MCP自动配置

```java
@AutoConfiguration
@ConditionalOnClass(McpSyncClient.class)
@EnableConfigurationProperties(McpProperties.class)
public class McpAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public McpSyncClientManager mcpSyncClientManager() {
        return new McpSyncClientManager();
    }

    @Bean
    @ConditionalOnMissingBean
    public MCPToolProvider mcpToolProvider(ToolRegistry toolRegistry,
                                            McpSyncClientManager clientManager) {
        return new MCPToolProvider(toolRegistry, clientManager);
    }
}
```

### 3.5 Redis记忆自动配置

```java
@AutoConfiguration
@ConditionalOnClass(RedisTemplate.class)
@ConditionalOnProperty(name = "agentflow.memory.store-type", havingValue = "redis")
@EnableConfigurationProperties(AgentFlowProperties.class)
public class RedisMemoryAutoConfiguration {

    @Bean
    @Primary
    public RedisMemoryStore redisMemoryStore(RedisTemplate<String, Object> redisTemplate,
                                              ObjectMapper objectMapper) {
        return new RedisMemoryStore(redisTemplate, objectMapper);
    }
}
```

---

## 4. Spring Boot Starter

### 4.1 `spring.factories` (Spring Boot 3.x 使用 imports)

```
# src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports

com.agentflow.config.AgentFlowAutoConfiguration
com.agentflow.config.DashScopeAutoConfiguration
com.agentflow.config.OpenAIAutoConfiguration
com.agentflow.config.OllamaAutoConfiguration
com.agentflow.config.McpAutoConfiguration
com.agentflow.config.RedisMemoryAutoConfiguration
```

### 4.2 配置属性类

```java
package com.agentflow.config;

@ConfigurationProperties(prefix = "agentflow")
public record AgentFlowProperties(

    /** 是否启用AgentFlow */
    boolean enabled = true,

    /** 核心配置 */
    CoreProperties core = new CoreProperties(),

    /** 记忆配置 */
    MemoryProperties memory = new MemoryProperties(),

    /** 模型配置 */
    ModelProperties model = new ModelProperties(),

    /** 推理配置 */
    ReasoningProperties reasoning = new ReasoningProperties()

) {
    public record CoreProperties(
        /** Agent扫描的基础包 */
        List<String> basePackages = List.of(),
        /** 默认使用的模型 */
        String defaultModel = "qwen-turbo",
        /** 最大并发Agent数 */
        int maxConcurrentAgents = 100
    ) {}

    public record ReasoningProperties(
        /** 最大推理迭代次数 */
        int maxIterations = 15,
        /** 单步超时 */
        Duration stepTimeout = Duration.ofSeconds(60),
        /** 是否允许并行工具调用 */
        boolean allowParallelTools = true,
        /** ReAct输出格式 */
        ReActReasoningLoop.ReActFormat reActFormat = ReActReasoningLoop.ReActFormat.XML_TAGS
    ) {}
}
```

### 4.3 `spring-configuration-metadata.json`

```json
{
  "properties": [
    {
      "name": "agentflow.enabled",
      "type": "java.lang.Boolean",
      "description": "Enable or disable AgentFlow framework.",
      "defaultValue": true
    },
    {
      "name": "agentflow.core.base-packages",
      "type": "java.util.List<java.lang.String>",
      "description": "Base packages to scan for @Agent components. Empty means auto-detect from main class.",
      "defaultValue": []
    },
    {
      "name": "agentflow.core.default-model",
      "type": "java.lang.String",
      "description": "Default model to use for all agents.",
      "defaultValue": "qwen-turbo"
    },
    {
      "name": "agentflow.memory.max-messages",
      "type": "java.lang.Integer",
      "description": "Maximum number of messages to keep in conversation memory.",
      "defaultValue": 100
    },
    {
      "name": "agentflow.memory.window-size",
      "type": "java.lang.Integer",
      "description": "Sliding window size for recent messages exposed to LLM.",
      "defaultValue": 20
    },
    {
      "name": "agentflow.memory.store-type",
      "type": "com.agentflow.memory.store.MemoryStoreType",
      "description": "Memory storage backend type.",
      "defaultValue": "in_memory"
    },
    {
      "name": "agentflow.model.default-model",
      "type": "java.lang.String",
      "description": "Default model name.",
      "defaultValue": "qwen-turbo"
    },
    {
      "name": "agentflow.model.fallback-enabled",
      "type": "java.lang.Boolean",
      "description": "Enable automatic model fallback on failure.",
      "defaultValue": true
    },
    {
      "name": "agentflow.reasoning.max-iterations",
      "type": "java.lang.Integer",
      "description": "Maximum iterations for reasoning loops.",
      "defaultValue": 15
    }
  ]
}
```

---

## 5. Starter 依赖结构

### 5.1 最小依赖

```xml
<!-- pom.xml: agent-framework-core -->
<dependencies>
    <!-- Spring Boot -->
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter</artifactId>
        <version>3.2.0</version>
        <optional>true</optional>
    </dependency>
    
    <!-- Slf4j -->
    <dependency>
        <groupId>org.slf4j</groupId>
        <artifactId>slf4j-api</artifactId>
        <optional>true</optional>
    </dependency>
    
    <!-- Jackson (JSON处理) -->
    <dependency>
        <groupId>com.fasterxml.jackson.core</groupId>
        <artifactId>jackson-databind</artifactId>
        <optional>true</optional>
    </dependency>
</dependencies>
```

### 5.2 完整集成BOM

```xml
<!-- 用户项目中的使用方式 -->
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>com.agentflow</groupId>
            <artifactId>agentflow-bom</artifactId>
            <version>1.0.0</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>

<dependencies>
    <!-- 核心框架 -->
    <dependency>
        <groupId>com.agentflow</groupId>
        <artifactId>agent-framework-core</artifactId>
    </dependency>
    
    <!-- Spring AI Alibaba (通义千问) -->
    <dependency>
        <groupId>com.alibaba.cloud.ai</groupId>
        <artifactId>spring-ai-alibaba-starter</artifactId>
    </dependency>
    
    <!-- 可选：Ollama本地模型 -->
    <dependency>
        <groupId>org.springframework.ai</groupId>
        <artifactId>spring-ai-ollama-spring-boot-starter</artifactId>
        <optional>true</optional>
    </dependency>
    
    <!-- 可选：Redis记忆存储 -->
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-data-redis</artifactId>
        <optional>true</optional>
    </dependency>
</dependencies>
```

---

## 6. application.yml 完整示例

```yaml
agentflow:
  enabled: true
  
  core:
    base-packages:
      - com.example.myapp.agents
    default-model: qwen-plus
    max-concurrent-agents: 50
  
  memory:
    max-messages: 200
    max-token-budget: 256000
    window-size: 30
    auto-compress: true
    compress-threshold: 80
    store-type: in_memory
    session-ttl: 24h

  model:
    default-model: qwen-plus
    load-balance-strategy: priority
    fallback-enabled: true
    fallback-models:
      - qwen-turbo
      - gpt-4o-mini
    providers:
      dashscope:
        enabled: true
      openai:
        enabled: true
      ollama:
        enabled: false
    
    rate-limits:
      qwen-plus:
        rpm: 200
        tpm: 1000000
        max-concurrent: 10
      qwen-turbo:
        rpm: 500
        tpm: 2000000
        max-concurrent: 20
    
    retry:
      max-retries: 3
      initial-backoff-ms: 1000
      backoff-multiplier: 2.0
      max-backoff-ms: 30000

  reasoning:
    max-iterations: 15
    step-timeout: 60s
    allow-parallel-tools: true
    react-format: xml_tags

  mcp:
    servers:
      - name: filesystem
        transport: stdio
        command: npx
        args: ["-y", "@modelcontextprotocol/server-filesystem", "/tmp/agentflow"]
        auto-reconnect: true

# Spring AI Alibaba配置
spring:
  ai:
    dashscope:
      api-key: ${DASHSCOPE_API_KEY}
      chat:
        options:
          model: qwen-plus
          temperature: 0.7
```

---

## 7. 启动流程

```
Spring Boot Application 启动
        │
        ▼
┌───────────────────────────────────────┐
│ 1. 加载AutoConfiguration.imports       │
│    ├── AgentFlowAutoConfiguration     │
│    ├── DashScopeAutoConfiguration     │
│    └── ... (条件配置)                  │
└───────────────────┬───────────────────┘
                    │
        ┌───────────▼───────────┐
        │ 2. 注册基础设施Bean      │
        │    ├── AgentRegistry   │
        │    ├── ToolRegistry    │
        │    ├── ModelRouter     │
        │    ├── ToolExecutor    │
        │    └── OrchestratorFactory │
        └───────────┬───────────┘
                    │
        ┌───────────▼───────────┐
        │ 3. BeanPostProcessor   │
        │    ├── 扫描@Agent      │
        │    ├── 注册Agent到Registry │
        │    └── 注册Tool到Registry  │
        └───────────┬───────────┘
                    │
        ┌───────────▼───────────┐
        │ 4. 连接MCP Servers     │
        │    └── 注册MCP工具      │
        └───────────┬───────────┘
                    │
        ┌───────────▼───────────┐
        │ 5. 发布AgentFlowReady  │
        │    Event               │
        └───────────┬───────────┘
                    │
                    ▼
              应用就绪，接受编排请求
```

---

## 8. Actuator端点

```java
@Component
@Endpoint(id = "agentflow")
public class AgentFlowEndpoint {

    private final AgentRegistry agentRegistry;
    private final ToolRegistry toolRegistry;
    private final ModelRouter modelRouter;

    @ReadOperation
    public Map<String, Object> info() {
        return Map.of(
            "agents", agentRegistry.findAll().stream()
                .map(a -> Map.of(
                    "name", a.getMetadata().name(),
                    "description", a.getMetadata().description(),
                    "model", a.getMetadata().model(),
                    "role", a.getMetadata().role(),
                    "tags", a.getMetadata().tags()
                )).toList(),
            "tools", toolRegistry.getAllTools().entrySet().stream()
                .map(e -> Map.of(
                    "agent", e.getKey(),
                    "toolCount", e.getValue().size(),
                    "toolNames", e.getValue().stream().map(ToolDefinition::getName).toList()
                )).toList()
        );
    }

    @ReadOperation
    public Map<String, Object> health() {
        return Map.of(
            "status", "UP",
            "agentCount", agentRegistry.size()
        );
    }
}
```

访问 `GET /actuator/agentflow` 查看Agent状态。
