# AgentFlow 核心模块详细设计

> **模块**: `com.agentflow.core` — Agent定义、注册发现、上下文、消息模型

---

## 1. 模块职责

```
core 模块是框架的基石，负责：
├── Agent 生命周期管理（定义 → 注册 → 实例化 → 销毁）
├── 基于注解的声明式Agent/Tool定义
├── 运行时上下文（AgentContext）的创建与传递
├── 消息模型（Message/AgentResponse）的标准化
├── SPI扩展点的注册与管理
└── 框架级事件总线（AgentEvent）
```

**核心原则**：本模块不依赖任何编排逻辑和模型层，保持零外部依赖（仅依赖Spring Core和SLF4J）。

---

## 2. 类图总览

```
┌──────────────────────────────────────────────────────────────┐
│                       Core Module                            │
├──────────────────────────────────────────────────────────────┤
│                                                              │
│  <<annotation>>          <<interface>>         <<interface>> │
│  ┌─────────────┐        ┌──────────────┐     ┌──────────────┐│
│  │   @Agent    │        │    Agent     │     │  AgentFactory││
│  └─────────────┘        └──────┬───────┘     └──────────────┘│
│  <<annotation>>                │                              │
│  ┌─────────────┐        ┌──────▼───────┐                     │
│  │   @Tool     │        │ AgentTemplate│  <<abstract>>       │
│  └─────────────┘        └──────────────┘                     │
│  <<annotation>>         ┌──────────────┐                     │
│  ┌──────────────┐       │AgentMetadata │                     │
│  │ @Orchestrate │       └──────────────┘                     │
│  └──────────────┘                                            │
│                                                              │
│  <<interface>>           <<class>>              <<class>>    │
│  ┌──────────────┐       ┌──────────────┐      ┌────────────┐│
│  │AgentRegistry │       │AgentScanner  │      │AgentContext ││
│  └──────────────┘       └──────────────┘      └────────────┘│
│  ┌──────────────┐       ┌──────────────┐      ┌────────────┐│
│  │ToolRegistry  │       │ToolScanner   │      │  Message   ││
│  └──────────────┘       └──────────────┘      └────────────┘│
│  ┌──────────────┐       ┌──────────────┐      ┌────────────┐│
│  │ToolExecutor  │       │AgentEventBus │      │AgentResponse││
│  └──────────────┘       └──────────────┘      └────────────┘│
│                                                              │
└──────────────────────────────────────────────────────────────┘
```

---

## 3. 注解体系详细定义

### 3.1 `@Agent` 注解

```java
package com.agentflow.core.annotation;

import java.lang.annotation.*;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Agent {

    /** Agent唯一标识，框架内不可重复 */
    String name();

    /** Agent描述，用于路由决策和人类可读 */
    String description() default "";

    /** 推理范式，默认ReAct */
    ReasoningMode reasoningMode() default ReasoningMode.REACT;

    /** 使用的模型名称，空表示使用全局默认模型 */
    String model() default "";

    /** 能力标签组，用于路由匹配和Agent发现 */
    String[] tags() default {};

    /** Agent在编排中的角色 */
    AgentRole role() default AgentRole.WORKER;

    /** 是否启用此Agent */
    boolean enabled() default true;

    /** 初始化优先级（越小越先初始化） */
    int order() default 0;

    /** 最大并发请求数（同一Agent实例） */
    int maxConcurrency() default Integer.MAX_VALUE;

    /** 请求超时时间（毫秒），0表示不限制 */
    long timeoutMillis() default 0;
}
```

### 3.2 `@Tool` 注解

```java
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Tool {

    /** 工具名称，默认使用方法名 */
    String name() default "";

    /** 工具描述，供LLM进行Function Calling决策 */
    String description();

    /** 工具执行失败时的处理策略 */
    ToolErrorStrategy onError() default ToolErrorStrategy.THROW;

    /** 工具执行超时（毫秒），0表示不限制 */
    long timeoutMillis() default 30_000;

    /** 工具返回结果是否需要LLM再次处理 */
    boolean requiresLLMProcessing() default true;
}
```

### 3.3 `@Param` 注解（工具参数）

```java
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface Param {

    /** 参数名称 */
    String value();

    /** 参数描述 */
    String description() default "";

    /** 是否必需 */
    boolean required() default true;

    /** 默认值（JSON字面量） */
    String defaultValue() default "";

    /** 枚举可选值（逗号分隔） */
    String[] enumValues() default {};
}
```

### 3.4 `@Orchestrate` 注解

```java
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Orchestrate {

    /** 编排模式 */
    OrchestrationMode mode();

    /** 参与Agent名称列表（Pipeline模式中定义顺序） */
    String[] agents() default {};

    /** 编排器自定义Bean名称（高级选项） */
    String orchestrator() default "";

    /** 最大迭代次数 */
    int maxIterations() default 10;

    /** 编排超时（毫秒） */
    long timeoutMillis() default 300_000;

    /** 执行描述 */
    String description() default "";
}
```

### 3.5 枚举类型

```java
public enum ReasoningMode {
    REACT,          // Thought → Action → Observation 循环
    PLAN_EXECUTE,   // Plan → Execute → Replan 循环
    DIRECT,         // 直接调用LLM（无推理循环）
    CUSTOM          // 自定义推理循环（需注册ReasoningLoop Bean）
}

public enum AgentRole {
    WORKER,         // 执行Agent，被动接收任务
    ROUTER,         // 路由Agent，决定任务分发
    SUPERVISOR,     // 主管Agent，协调多个Worker
    OBSERVER        // 观察Agent，只读不写（监控/审计用）
}

public enum OrchestrationMode {
    PIPELINE,       // 顺序流水线
    MAP_REDUCE,     // 并行Map-Reduce
    ROUTER,         // 条件路由
    SUPERVISOR,     // 分层监督
    COLLABORATIVE   // 对话协作
}

public enum ToolErrorStrategy {
    THROW,          // 抛出异常，终止推理
    RETURN_ERROR,   // 返回错误信息给LLM（让其自行修正）
    RETRY,          // 重试指定次数
    SKIP            // 跳过此工具继续推理
}
```

---

## 4. Agent接口与实现体系

### 4.1 `Agent` 核心接口

```java
package com.agentflow.core;

public interface Agent {

    /** 获取Agent元数据 */
    AgentMetadata getMetadata();

    /** 接收消息，执行推理，返回响应 */
    AgentResponse receive(AgentContext context, Message message);

    /** 异步接收消息 */
    default CompletableFuture<AgentResponse> receiveAsync(AgentContext context, Message message) {
        return CompletableFuture.supplyAsync(() -> receive(context, message));
    }

    /** 获取Agent可用的工具定义列表 */
    List<ToolDefinition> getTools();

    /** 生命周期：初始化回调 */
    default void onInit(AgentContext context) {}

    /** 生命周期：销毁回调 */
    default void onDestroy(AgentContext context) {}

    /** 验证此Agent是否能处理该消息（用于Router决策） */
    default boolean canHandle(Message message) { return true; }
}
```

### 4.2 `AgentMetadata`（不可变元数据）

```java
public record AgentMetadata(
    String name,
    String description,
    ReasoningMode reasoningMode,
    String model,
    Set<String> tags,
    AgentRole role,
    int order,
    int maxConcurrency,
    long timeoutMillis,
    Class<?> agentClass
) {
    public static AgentMetadata fromAnnotation(Agent annotation, Class<?> clazz) {
        return new AgentMetadata(
            annotation.name(),
            annotation.description(),
            annotation.reasoningMode(),
            annotation.model(),
            Set.of(annotation.tags()),
            annotation.role(),
            annotation.order(),
            annotation.maxConcurrency(),
            annotation.timeoutMillis(),
            clazz
        );
    }
}
```

### 4.3 `AgentTemplate` 抽象类（完整版）

```java
package com.agentflow.core;

public abstract class AgentTemplate implements Agent, ApplicationContextAware {

    protected final AgentMetadata metadata;
    protected ReasoningLoop reasoningLoop;
    protected ModelProvider modelProvider;
    protected ApplicationContext applicationContext;

    /**
     * 构造器：从@Agent注解自动构建元数据
     */
    protected AgentTemplate() {
        Agent annotation = this.getClass().getAnnotation(Agent.class);
        if (annotation == null) {
            throw new AgentDefinitionException(
                "Agent class must be annotated with @Agent: " + this.getClass().getName());
        }
        this.metadata = AgentMetadata.fromAnnotation(annotation, this.getClass());
    }

    @Override
    public void setApplicationContext(ApplicationContext ctx) {
        this.applicationContext = ctx;
        this.reasoningLoop = resolveReasoningLoop(ctx);
        this.modelProvider = resolveModelProvider(ctx);
    }

    // ========== 模板方法 ==========

    @Override
    public AgentResponse receive(AgentContext context, Message message) {
        long startTime = System.currentTimeMillis();

        try {
            // 1. 前置处理（钩子）
            Message processed = preProcess(context, message);
            context.getMemory().saveInput(context, processed);

            // 2. 推理循环（核心）
            ReasoningResult reasoningResult = reasoningLoop.execute(
                context, processed, getTools()
            );

            // 3. 后置处理（钩子）
            AgentResponse response = postProcess(context, reasoningResult);
            context.getMemory().saveOutput(context, response);

            // 4. 发布事件
            publishAgentEvent(context, response, System.currentTimeMillis() - startTime);

            return response;
        } catch (Exception e) {
            return handleError(context, message, e);
        }
    }

    // ========== 钩子方法（子类可选覆盖） ==========

    /** 消息预处理：过滤、增强、上下文注入 */
    protected Message preProcess(AgentContext context, Message message) {
        return message;
    }

    /** 推理结果后处理：格式化、过滤、校验 */
    protected AgentResponse postProcess(AgentContext context, ReasoningResult result) {
        if (result.isSuccess()) {
            return AgentResponse.finalAnswer(result.getFinalAnswer(), result.getTokenUsage());
        }
        return AgentResponse.error(result.getErrorMessage());
    }

    /** 异常处理：重试？降级？透传？ */
    protected AgentResponse handleError(AgentContext context, Message message, Exception e) {
        publishErrorEvent(context, e);
        return AgentResponse.error("Agent execution failed: " + e.getMessage());
    }

    // ========== 工具扫描 ==========

    @Override
    public List<ToolDefinition> getTools() {
        List<ToolDefinition> tools = new ArrayList<>();
        for (Method method : this.getClass().getMethods()) {
            Tool toolAnnotation = method.getAnnotation(Tool.class);
            if (toolAnnotation != null) {
                tools.add(ToolDefinition.fromMethod(method, toolAnnotation, this));
            }
        }
        return Collections.unmodifiableList(tools);
    }

    // ========== 内部方法 ==========

    private ReasoningLoop resolveReasoningLoop(ApplicationContext ctx) {
        // 按ReasoningMode查找匹配的ReasoningLoop Bean
        return ctx.getBeansOfType(ReasoningLoop.class).values().stream()
            .filter(loop -> loop.getMode() == metadata.reasoningMode())
            .findFirst()
            .orElseThrow(() -> new AgentDefinitionException(
                "No ReasoningLoop found for mode: " + metadata.reasoningMode()));
    }

    private ModelProvider resolveModelProvider(ApplicationContext ctx) {
        if (metadata.model().isEmpty()) {
            return ctx.getBean(ModelProvider.class); // 默认
        }
        return ctx.getBeansOfType(ModelProvider.class).values().stream()
            .filter(p -> p.supports(metadata.model()))
            .findFirst()
            .orElseThrow(() -> new AgentDefinitionException(
                "No ModelProvider found for model: " + metadata.model()));
    }

    private void publishAgentEvent(AgentContext ctx, AgentResponse resp, long durationMs) {
        AgentEvent event = AgentEvent.completed(ctx.getAgentId(), ctx.getSessionId(),
            metadata.name(), durationMs, resp);
        applicationContext.publishEvent(event);
    }

    private void publishErrorEvent(AgentContext ctx, Exception e) {
        AgentEvent event = AgentEvent.failed(ctx.getAgentId(), ctx.getSessionId(),
            metadata.name(), e);
        applicationContext.publishEvent(event);
    }
}
```

### 4.4 工具定义 `ToolDefinition`

```java
package com.agentflow.core;

public class ToolDefinition {
    private final String name;
    private final String description;
    private final List<ParameterDefinition> parameters;
    private final Method method;
    private final Object targetInstance;
    private final ToolErrorStrategy errorStrategy;
    private final long timeoutMillis;
    private final boolean requiresLLMProcessing;

    public static ToolDefinition fromMethod(Method method, Tool annotation, Object target) {
        String name = annotation.name().isEmpty() ? method.getName() : annotation.name();
        List<ParameterDefinition> params = new ArrayList<>();
        for (Parameter param : method.getParameters()) {
            Param paramAnnotation = param.getAnnotation(Param.class);
            if (paramAnnotation != null) {
                params.add(ParameterDefinition.fromAnnotation(paramAnnotation, param));
            }
        }
        return new ToolDefinition(name, annotation.description(), params, method, target,
            annotation.onError(), annotation.timeoutMillis(), annotation.requiresLLMProcessing());
    }

    /**
     * 生成OpenAI/Function Calling兼容的JSON Schema
     */
    public Map<String, Object> toFunctionSchema() {
        Map<String, Object> function = new LinkedHashMap<>();
        function.put("name", name);
        function.put("description", description);

        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("type", "object");
        Map<String, Object> properties = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();

        for (ParameterDefinition p : this.parameters) {
            Map<String, Object> prop = new LinkedHashMap<>();
            prop.put("type", p.type().toJsonType());
            prop.put("description", p.description());
            properties.put(p.name(), prop);
            if (p.required()) required.add(p.name());
        }
        parameters.put("properties", properties);
        if (!required.isEmpty()) parameters.put("required", required);

        function.put("parameters", parameters);
        return function;
    }
}

public record ParameterDefinition(
    String name,
    String description,
    ParameterType type,
    boolean required,
    String defaultValue,
    String[] enumValues
) {
    public static ParameterDefinition fromAnnotation(Param annotation, Parameter param) {
        return new ParameterDefinition(
            annotation.value(),
            annotation.description(),
            ParameterType.fromJavaType(param.getType()),
            annotation.required(),
            annotation.defaultValue(),
            annotation.enumValues()
        );
    }
}

public enum ParameterType {
    STRING, NUMBER, BOOLEAN, OBJECT, ARRAY;

    public String toJsonType() {
        return switch (this) {
            case STRING -> "string";
            case NUMBER -> "number";
            case BOOLEAN -> "boolean";
            case OBJECT -> "object";
            case ARRAY -> "array";
        };
    }

    public static ParameterType fromJavaType(Class<?> clazz) {
        if (clazz == String.class) return STRING;
        if (Number.class.isAssignableFrom(clazz) || 
            clazz == int.class || clazz == long.class || 
            clazz == double.class || clazz == float.class) return NUMBER;
        if (clazz == boolean.class || clazz == Boolean.class) return BOOLEAN;
        if (clazz.isArray() || Collection.class.isAssignableFrom(clazz)) return ARRAY;
        return OBJECT;
    }
}
```

---

## 5. 注册与发现机制

### 5.1 `AgentRegistry` 接口

```java
package com.agentflow.core.registry;

public interface AgentRegistry {

    /** 注册Agent */
    void register(Agent agent);

    /** 注销Agent */
    void unregister(String agentName);

    /** 按名称获取 */
    Optional<Agent> get(String name);

    /** 按标签获取 */
    List<Agent> findByTags(String... tags);

    /** 按角色获取 */
    List<Agent> findByRole(AgentRole role);

    /** 按推理模式获取 */
    List<Agent> findByReasoningMode(ReasoningMode mode);

    /** 获取所有Agent */
    Collection<Agent> findAll();

    /** 获取Agent元数据 */
    Optional<AgentMetadata> getMetadata(String name);

    /** 获取所有Agent元数据 */
    List<AgentMetadata> getAllMetadata();

    /** 是否存在 */
    boolean contains(String name);

    /** Agent数量 */
    int size();
}
```

### 5.2 `AgentScanner` — 自动扫描注册

```java
package com.agentflow.core.registry;

@Component
public class AgentScanner implements BeanPostProcessor, ApplicationContextAware {

    private final AgentRegistry registry;
    private final ToolRegistry toolRegistry;
    private ApplicationContext applicationContext;

    /**
     * BeanPostProcessor: 检测@Agent注解的Bean，自动注册
     */
    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
        Class<?> clazz = AopUtils.getTargetClass(bean);  // 处理AOP代理

        // 处理@Agent
        Agent agentAnnotation = clazz.getAnnotation(Agent.class);
        if (agentAnnotation != null && agentAnnotation.enabled()) {
            if (!(bean instanceof Agent)) {
                throw new AgentDefinitionException(
                    "@Agent class must implement Agent interface: " + clazz.getName());
            }
            registry.register((Agent) bean);
            registerTools((Agent) bean);
            log.info("Registered Agent: {} [{}]", agentAnnotation.name(), clazz.getSimpleName());
        }

        return bean;
    }

    private void registerTools(Agent agent) {
        for (ToolDefinition tool : agent.getTools()) {
            toolRegistry.register(agent.getMetadata().name(), tool);
        }
    }
}
```

### 5.3 `ToolRegistry` 接口

```java
package com.agentflow.core.registry;

public interface ToolRegistry {

    /** 注册工具（绑定到Agent） */
    void register(String agentName, ToolDefinition tool);

    /** 注销工具 */
    void unregister(String agentName, String toolName);

    /** 获取Agent的所有工具 */
    List<ToolDefinition> getTools(String agentName);

    /** 获取全局所有工具 */
    Map<String, List<ToolDefinition>> getAllTools();

    /** 按名称查找工具（跨Agent） */
    Optional<ToolDefinition> findByName(String toolName);

    /** 搜索工具（按名称/描述模糊匹配） */
    List<ToolDefinition> search(String keyword);
}
```

### 5.4 默认实现 `InMemoryAgentRegistry`

```java
package com.agentflow.core.registry;

@Primary
@Component
public class InMemoryAgentRegistry implements AgentRegistry {

    private final ConcurrentHashMap<String, Agent> agents = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AgentMetadata> metadataMap = new ConcurrentHashMap<>();

    // 按标签倒排索引（加速查找）
    private final ConcurrentHashMap<String, Set<String>> tagIndex = new ConcurrentHashMap<>();

    // 按角色倒排索引
    private final ConcurrentHashMap<AgentRole, Set<String>> roleIndex = new ConcurrentHashMap<>();

    // 读写锁（保证并发安全）
    private final ReadWriteLock lock = new ReentrantReadWriteLock();

    @Override
    public void register(Agent agent) {
        lock.writeLock().lock();
        try {
            String name = agent.getMetadata().name();
            if (agents.containsKey(name)) {
                throw new AgentDefinitionException("Duplicate agent name: " + name);
            }
            agents.put(name, agent);
            metadataMap.put(name, agent.getMetadata());

            // 更新倒排索引
            for (String tag : agent.getMetadata().tags()) {
                tagIndex.computeIfAbsent(tag, k -> ConcurrentHashMap.newKeySet()).add(name);
            }
            roleIndex.computeIfAbsent(agent.getMetadata().role(), 
                k -> ConcurrentHashMap.newKeySet()).add(name);
        } finally {
            lock.writeLock().unlock();
        }
    }

    @Override
    public List<Agent> findByTags(String... tags) {
        lock.readLock().lock();
        try {
            if (tags.length == 0) return List.of();
            Set<String> result = new HashSet<>(tagIndex.getOrDefault(tags[0], Set.of()));
            for (int i = 1; i < tags.length; i++) {
                result.retainAll(tagIndex.getOrDefault(tags[i], Set.of()));
            }
            return result.stream().map(agents::get).filter(Objects::nonNull).toList();
        } finally {
            lock.readLock().unlock();
        }
    }

    // ... 其他方法实现类似模式
}
```

---

## 6. 上下文与消息模型

### 6.1 `AgentContext`（完整设计）

```java
package com.agentflow.core.context;

public class AgentContext {

    // ===== 不可变标识 =====
    private final String agentId;       // 当前Agent实例ID
    private final String sessionId;     // 会话ID（贯穿一次编排）
    private final String orchestrationId; // 编排ID

    // ===== 模型配置 =====
    private String model;               // 使用的模型名（可运行时切换）
    private Map<String, Object> modelParams; // temperature, max_tokens等

    // ===== 记忆引用 =====
    private Memory memory;

    // ===== 扩展属性（线程安全） =====
    private final ConcurrentHashMap<String, Object> attributes;

    // ===== 父上下文（嵌套编排时使用） =====
    private final AgentContext parent;

    // ===== 度量收集 =====
    private final AgentMetrics metrics;

    // 构造器（Builder模式）
    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private String agentId;
        private String sessionId = UUID.randomUUID().toString();
        private String orchestrationId;
        private String model;
        private Map<String, Object> modelParams = new HashMap<>();
        private Memory memory;
        private Map<String, Object> attributes = new ConcurrentHashMap<>();
        private AgentContext parent;

        public Builder agentId(String id) { this.agentId = id; return this; }
        public Builder sessionId(String id) { this.sessionId = id; return this; }
        public Builder orchestrationId(String id) { this.orchestrationId = id; return this; }
        public Builder model(String m) { this.model = m; return this; }
        public Builder modelParams(Map<String, Object> params) { this.modelParams = params; return this; }
        public Builder memory(Memory m) { this.memory = m; return this; }
        public Builder attribute(String key, Object value) { attributes.put(key, value); return this; }
        public Builder parent(AgentContext p) { this.parent = p; return this; }

        public AgentContext build() {
            return new AgentContext(agentId, sessionId, orchestrationId,
                model, modelParams, memory, attributes, parent);
        }
    }

    // ===== 便捷方法 =====

    /** 创建子上下文（嵌套编排） */
    public AgentContext createChildContext(String agentId) {
        return AgentContext.builder()
            .agentId(agentId)
            .sessionId(this.sessionId)
            .orchestrationId(this.orchestrationId)
            .model(this.model)
            .memory(this.memory)
            .parent(this)
            .build();
    }

    /** 获取/设置扩展属性 */
    @SuppressWarnings("unchecked")
    public <T> T getAttribute(String key) {
        return (T) attributes.get(key);
    }
    public void setAttribute(String key, Object value) {
        attributes.put(key, value);
    }

    /** 获取祖先上下文（用于查找全局配置） */
    public AgentContext getRootContext() {
        AgentContext current = this;
        while (current.parent != null) current = current.parent;
        return current;
    }

    public AgentMetrics getMetrics() { return metrics; }
}
```

### 6.2 `Message` 模型

```java
package com.agentflow.core.message;

public class Message {

    public enum Role {
        SYSTEM,     // 系统提示
        USER,       // 用户输入
        ASSISTANT,  // Agent响应
        TOOL,       // 工具返回结果
        SYSTEM_EVENT // 框架事件（编排状态变化等）
    }

    private final String id;
    private final Role role;
    private final String content;
    private final Map<String, Object> metadata;
    private final Instant timestamp;
    private final String parentMessageId;  // 引用消息（形成对话链）
    private final Integer tokenCount;      // 预计算的Token数（可选）

    // 工厂方法
    public static Message user(String content) {
        return new Message(UUID.randomUUID().toString(), Role.USER, content, 
            Map.of(), Instant.now(), null, null);
    }

    public static Message system(String content) {
        return new Message(UUID.randomUUID().toString(), Role.SYSTEM, content,
            Map.of(), Instant.now(), null, null);
    }

    public static Message assistant(String content, String parentId) {
        return new Message(UUID.randomUUID().toString(), Role.ASSISTANT, content,
            Map.of(), Instant.now(), parentId, null);
    }

    public static Message toolResult(String toolName, String result, String parentId) {
        return new Message(UUID.randomUUID().toString(), Role.TOOL, result,
            Map.of("tool_name", toolName), Instant.now(), parentId, null);
    }

    /** 携带元数据 */
    public Message withMetadata(String key, Object value) {
        Map<String, Object> newMeta = new HashMap<>(this.metadata);
        newMeta.put(key, value);
        return new Message(id, role, content, 
            Collections.unmodifiableMap(newMeta), timestamp, parentMessageId, tokenCount);
    }

    /** 转换为LLM API消息格式 */
    public Map<String, Object> toApiFormat() {
        return Map.of("role", role.name().toLowerCase(), "content", content);
    }
}
```

### 6.3 `AgentResponse` 模型

```java
package com.agentflow.core.message;

public class AgentResponse {

    public enum Status { SUCCESS, ERROR, TIMEOUT, CANCELLED }

    private final Status status;
    private final String content;
    private final boolean isFinal;
    private final List<ToolCall> toolCalls;
    private final Map<String, String> metadata;
    private final TokenUsage tokenUsage;
    private final long durationMillis;

    /** 最终回答 */
    public static AgentResponse finalAnswer(String content, TokenUsage usage) {
        return new AgentResponse(Status.SUCCESS, content, true, 
            List.of(), Map.of(), usage, 0);
    }

    /** 工具调用请求 */
    public static AgentResponse toolCall(List<ToolCall> calls, TokenUsage usage) {
        return new AgentResponse(Status.SUCCESS, null, false, 
            calls, Map.of(), usage, 0);
    }

    /** 错误 */
    public static AgentResponse error(String errorMessage) {
        return new AgentResponse(Status.ERROR, errorMessage, true,
            List.of(), Map.of(), null, 0);
    }

    /** 携带元数据 */
    public AgentResponse withMetadata(String key, String value) {
        Map<String, String> newMeta = new HashMap<>(this.metadata);
        newMeta.put(key, value);
        return new AgentResponse(status, content, isFinal, toolCalls, 
            Collections.unmodifiableMap(newMeta), tokenUsage, durationMillis);
    }

    /** 获取元数据（用于Router等编排模式） */
    public String getMetadata(String key) {
        return metadata.get(key);
    }
}
```

### 6.4 `ToolCall` 与 `ToolResult`

```java
public record ToolCall(
    String id,
    String functionName,
    Map<String, Object> arguments
) {
    public static ToolCall of(String name, Map<String, Object> args) {
        return new ToolCall(UUID.randomUUID().toString(), name, args);
    }
}

public record ToolResult(
    String toolCallId,
    String output,
    boolean success,
    String errorMessage,
    long durationMillis
) {
    public static ToolResult success(String callId, String output, long durationMs) {
        return new ToolResult(callId, output, true, null, durationMs);
    }

    public static ToolResult failure(String callId, String error, long durationMs) {
        return new ToolResult(callId, null, false, error, durationMs);
    }
}
```

---

## 7. 事件系统

### 7.1 `AgentEvent`

```java
package com.agentflow.core.event;

@Getter
public class AgentEvent extends ApplicationEvent {

    public enum EventType {
        AGENT_STARTED,      // Agent开始执行
        AGENT_COMPLETED,    // Agent执行完成
        AGENT_FAILED,       // Agent执行失败
        AGENT_TIMEOUT,      // Agent执行超时
        TOOL_CALL_STARTED,  // 工具调用开始
        TOOL_CALL_COMPLETED,// 工具调用完成
        TOOL_CALL_FAILED,   // 工具调用失败
        ORCHESTRATION_STARTED,
        ORCHESTRATION_COMPLETED,
        ORCHESTRATION_FAILED
    }

    private final EventType type;
    private final String agentId;
    private final String sessionId;
    private final String agentName;
    private final Map<String, Object> payload;
    private final Instant timestamp;

    public static AgentEvent completed(String agentId, String sessionId, 
                                        String name, long durationMs, AgentResponse response) {
        return new AgentEvent(EventType.AGENT_COMPLETED, agentId, sessionId, name,
            Map.of("durationMs", durationMs, "response", response), Instant.now());
    }

    public static AgentEvent failed(String agentId, String sessionId, 
                                     String name, Exception error) {
        return new AgentEvent(EventType.AGENT_FAILED, agentId, sessionId, name,
            Map.of("error", error.getMessage()), Instant.now());
    }
}
```

### 7.2 事件监听示例

```java
@Component
public class AgentMetricsCollector {

    private final MeterRegistry meterRegistry;

    @EventListener
    public void onAgentCompleted(AgentEvent event) {
        if (event.getType() == EventType.AGENT_COMPLETED) {
            long durationMs = (long) event.getPayload().get("durationMs");
            meterRegistry.timer("agent.execution.time", 
                "agent", event.getAgentName()).record(durationMs, TimeUnit.MILLISECONDS);
            meterRegistry.counter("agent.execution.count",
                "agent", event.getAgentName()).increment();
        }
    }
}
```

---

## 8. 初始化流程

```
Spring ApplicationContext 启动
        │
        ▼
┌───────────────────────────────┐
│  AgentAutoConfiguration       │  ← 激活核心配置
│  ├── AgentRegistry Bean       │
│  ├── ToolRegistry Bean        │
│  └── AgentScanner Bean        │
└───────────────┬───────────────┘
                │
        ┌───────▼───────┐
        │ BeanPostProcessor│
        │ postProcessAfter │   ← 遍历所有Bean
        │ Initialization   │
        └───────┬───────┘
                │
        ┌───────▼──────────────┐
        │ 检测@Agent注解        │
        │  └→ 验证 implements Agent│
        │  └→ AgentRegistry.register()│
        │  └→ ToolRegistry.register() │
        │  └→ 发布 AgentRegistered   │
        └──────────────────────┘
                │
        ┌───────▼──────────────┐
        │ 检测@Orchestrate注解  │
        │  └→ 构建OrchestrationDef│
        │  └→ 注册到OrchestrationRegistry│
        └──────────────────────┘
                │
                ▼
        框架就绪，等待调用
```

---

## 9. 异常层次

```
AgentFlowException (RuntimeException)
├── AgentDefinitionException      // Agent定义错误（缺少注解、重复名称）
├── AgentNotFoundException        // 未找到Agent
├── AgentExecutionException       // Agent执行异常
│   ├── AgentTimeoutException     // 执行超时
│   └── AgentConcurrencyException // 并发超限
├── ToolExecutionException        // 工具执行异常
├── OrchestrationException        // 编排异常
│   ├── CycleDetectedException    // 循环依赖
│   └── MaxIterationException     // 超过最大迭代
├── ModelException                // 模型调用异常
│   ├── ModelNotFoundException    // 模型未找到
│   └── ModelRateLimitException   // 限流
└── ConfigurationException        // 配置错误
```

---

## 10. 线程安全保证

| 组件 | 安全策略 | 说明 |
|------|---------|------|
| `InMemoryAgentRegistry` | `ReentrantReadWriteLock` | 读多写少，读写锁优化 |
| `AgentContext.attributes` | `ConcurrentHashMap` | 高并发读写 |
| `AgentTemplate.receive()` | 无状态设计 | 每次调用创建新的内部状态 |
| `ToolExecutor` | `Semaphore` 限流 | 按Agent的maxConcurrency控制 |
| `Message` | 不可变对象 | 所有字段final，安全共享 |
| `AgentResponse` | 不可变对象 | Builder构建，不可变 |
