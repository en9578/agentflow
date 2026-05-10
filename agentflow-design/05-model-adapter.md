# AgentFlow 模型适配层详细设计

> **模块**: `com.agentflow.model` — 统一模型抽象、多Provider适配、Token管理、流式、降级

---

## 1. 模型适配层架构

```
┌──────────────────────────────────────────────────────────────┐
│                   Model Adapter Layer                         │
├──────────────────────────────────────────────────────────────┤
│                                                              │
│  ┌──────────────────────────────────────────────────────┐    │
│  │                  ModelRouter                          │    │
│  │  根据modelName自动选择Provider + 负载均衡 + 降级      │    │
│  └──────────────────────┬───────────────────────────────┘    │
│                         │                                     │
│  <<interface>>          │          <<interface>>              │
│  ┌────────────────┐     │     ┌────────────────────┐         │
│  │ ModelProvider  │◄────┼────►│StreamingModelProv. │         │
│  │ supports(name) │     │     │ stream(request)    │         │
│  │ call(request)  │     │     └────────┬───────────┘         │
│  └───────┬────────┘     │              │                      │
│          │              │              │                      │
│  ┌───────┼──────┬───────┼──────┬───────┼──────────┐          │
│  ▼       ▼      ▼       ▼      ▼       ▼          ▼          │
│ ┌──────┐┌──────┐┌──────┐┌──────┐┌──────┐┌──────────┐        │
│ │DashS.││OpenAI││Ollama││vLLM ││Azure ││ Custom   │        │
│ │Prov. ││Prov. ││Prov. ││Prov. ││Prov. ││ Provider │        │
│ └──────┘└──────┘└──────┘└──────┘└──────┘└──────────┘        │
│                                                              │
│  ┌──────────────────────────────────────────────────────┐    │
│  │              Advanced Features                        │    │
│  │  ┌──────────┐ ┌──────────┐ ┌──────────┐ ┌──────────┐ │    │
│  │  │Fallback  │ │RateLimit │ │Retry     │ │Cache     │ │    │
│  │  │Manager   │ │Manager   │ │Manager   │ │Manager   │ │    │
│  │  └──────────┘ └──────────┘ └──────────┘ └──────────┘ │    │
│  └──────────────────────────────────────────────────────┘    │
│                                                              │
└──────────────────────────────────────────────────────────────┘
```

---

## 2. 核心接口

### 2.1 `ModelProvider`

```java
package com.agentflow.model;

public interface ModelProvider {

    /** Provider名称 */
    String getName();

    /** 是否支持该模型 */
    boolean supports(String modelName);

    /** 同步调用 */
    ModelResponse call(ModelRequest request);

    /** 异步调用 */
    default CompletableFuture<ModelResponse> callAsync(ModelRequest request) {
        return CompletableFuture.supplyAsync(() -> call(request));
    }

    /** 获取支持的模型列表 */
    List<ModelInfo> getSupportedModels();

    /** 获取健康状态 */
    ProviderHealth getHealth();

    /** Provider优先级（越高越优先） */
    default int getPriority() { return 0; }
}

public interface StreamingModelProvider extends ModelProvider {

    /** 流式调用 */
    Flux<ModelChunk> stream(ModelRequest request);

    @Override
    default boolean supportsStreaming() { return true; }
}

public record ModelChunk(
    String content,
    boolean isLast,
    TokenUsage tokenUsage,
    String finishReason,
    Map<String, Object> metadata
) {}

public record ModelInfo(
    String name,
    String provider,
    long contextWindow,        // 上下文窗口大小（Token）
    long maxOutputTokens,      // 最大输出Token
    boolean supportsFunctionCalling,
    boolean supportsStreaming,
    boolean supportsVision,
    BigDecimal pricePer1KInputTokens,
    BigDecimal pricePer1KOutputTokens
) {}
```

### 2.2 `ModelRequest` 与 `ModelResponse`

```java
package com.agentflow.model;

@Data @Builder
public class ModelRequest {

    /** 模型名称 */
    private String model;

    /** 消息列表 */
    private List<Message> messages;

    /** 工具定义（Function Calling） */
    private List<ToolDefinition> tools;

    /** 工具选择策略 */
    private ToolChoice toolChoice;  // AUTO | NONE | REQUIRED | specific function

    /** 模型参数 */
    private Map<String, Object> parameters;

    /** 调用超时 */
    private Duration timeout;

    /** 重试配置 */
    private RetryConfig retryConfig;

    /** 请求上下文 */
    private AgentContext context;

    /** 请求ID（用于追踪） */
    private String requestId;

    // 便捷Builder
    public static class ModelRequestBuilder {
        private String requestId = UUID.randomUUID().toString();
        private Duration timeout = Duration.ofSeconds(60);
        private ToolChoice toolChoice = ToolChoice.AUTO;
        private Map<String, Object> parameters = new HashMap<>();
    }

    public enum ToolChoice {
        AUTO,       // 模型自行决定
        NONE,       // 不使用工具
        REQUIRED    // 必须使用工具
    }

    public record RetryConfig(
        int maxRetries,
        Duration initialBackoff,
        double backoffMultiplier,
        Duration maxBackoff
    ) {
        public static RetryConfig defaults() {
            return new RetryConfig(3, Duration.ofSeconds(1), 2.0, Duration.ofSeconds(30));
        }
    }
}

@Data @Builder
public class ModelResponse {

    /** 响应内容 */
    private String content;

    /** 工具调用列表 */
    private List<ToolCall> toolCalls;

    /** Finish Reason (stop, length, tool_calls, content_filter) */
    private String finishReason;

    /** Token用量 */
    private TokenUsage tokenUsage;

    /** 提供商元数据 */
    private Map<String, Object> providerMetadata;

    /** 请求ID（对应ModelRequest.requestId） */
    @Builder.Default
    private String requestId = "";

    /** 延迟（毫秒） */
    private long latencyMillis;
}
```

### 2.3 `TokenUsage`

```java
@Data @Builder
public class TokenUsage {

    /** 输入Token数 */
    private final long inputTokens;

    /** 输出Token数 */
    private final long outputTokens;

    /** 总Token数（包括推理Token等） */
    private final long totalTokens;

    /** 缓存命中Token数（如Anthropic的cache） */
    private final long cacheHitTokens;

    /** 缓存创建Token数 */
    private final long cacheCreationTokens;

    public static TokenUsage empty() {
        return new TokenUsage(0, 0, 0, 0, 0);
    }

    /** 合并两个TokenUsage */
    public TokenUsage merge(TokenUsage other) {
        if (other == null) return this;
        return new TokenUsage(
            this.inputTokens + other.inputTokens,
            this.outputTokens + other.outputTokens,
            this.totalTokens + other.totalTokens,
            this.cacheHitTokens + other.cacheHitTokens,
            this.cacheCreationTokens + other.cacheCreationTokens
        );
    }

    /** 估算费用 */
    public BigDecimal estimateCost(BigDecimal inputPrice, BigDecimal outputPrice) {
        return inputPrice.multiply(BigDecimal.valueOf(inputTokens / 1000.0))
            .add(outputPrice.multiply(BigDecimal.valueOf(outputTokens / 1000.0)));
    }
}
```

### 2.4 `ProviderHealth`

```java
public enum ProviderHealth {
    HEALTHY,        // 正常
    DEGRADED,       // 降级（高延迟）
    RATE_LIMITED,   // 被限流
    UNAVAILABLE     // 不可用
}
```

---

## 3. ModelRouter 实现

```java
package com.agentflow.model;

@Component
@Slf4j
public class ModelRouter {

    private final List<ModelProvider> providers;
    private final ModelRouterConfig config;

    public record ModelRouterConfig(
        /** 负载均衡策略 */
        LoadBalanceStrategy loadBalanceStrategy,

        /** 是否启用降级 */
        boolean fallbackEnabled,

        /** 降级模型列表（优先级从高到低） */
        List<String> fallbackModels
    ) {
        public static ModelRouterConfig defaults() {
            return new ModelRouterConfig(
                LoadBalanceStrategy.PRIORITY,
                true,
                List.of()
            );
        }
    }

    public enum LoadBalanceStrategy {
        PRIORITY,       // 按优先级选择
        ROUND_ROBIN,    // 轮询
        LEAST_USED,     // 最少使用
        RANDOM          // 随机
    }

    /**
     * 路由到一个ModelProvider并执行调用
     * 含自动降级逻辑
     */
    public ModelResponse route(ModelRequest request) {
        // 1. 找到匹配的Provider
        List<ModelProvider> candidates = findProviders(request.getModel());

        if (candidates.isEmpty()) {
            // 尝试降级模型
            if (config.fallbackEnabled()) {
                return tryFallback(request);
            }
            throw new ModelNotFoundException(
                "No provider found for model: " + request.getModel());
        }

        // 2. 按策略选择一个Provider
        ModelProvider selected = selectProvider(candidates);

        // 3. 调用（含重试）
        return callWithCircuitBreaker(selected, request, candidates);
    }

    /**
     * 流式调用
     */
    public Flux<ModelChunk> routeStream(ModelRequest request) {
        List<ModelProvider> candidates = findProviders(request.getModel()).stream()
            .filter(p -> p instanceof StreamingModelProvider)
            .toList();

        if (candidates.isEmpty()) {
            return Flux.error(new ModelNotFoundException(
                "No streaming provider found for: " + request.getModel()));
        }

        StreamingModelProvider provider = (StreamingModelProvider) selectProvider(candidates);
        return provider.stream(request);
    }

    /** 根据模型名查找Provider */
    private List<ModelProvider> findProviders(String modelName) {
        return providers.stream()
            .filter(p -> p.supports(modelName) && p.getHealth() != ProviderHealth.UNAVAILABLE)
            .sorted(Comparator.comparingInt(ModelProvider::getPriority).reversed())
            .toList();
    }

    /** Provider选择 */
    private ModelProvider selectProvider(List<ModelProvider> candidates) {
        return switch (config.loadBalanceStrategy()) {
            case PRIORITY -> candidates.get(0);  // 已按优先级排序
            case ROUND_ROBIN -> roundRobinSelect(candidates);
            case RANDOM -> candidates.get(ThreadLocalRandom.current().nextInt(candidates.size()));
            case LEAST_USED -> leastUsedSelect(candidates);
        };
    }

    /** 带熔断的调用 */
    private ModelResponse callWithCircuitBreaker(ModelProvider provider, 
                                                  ModelRequest request,
                                                  List<ModelProvider> alternates) {
        try {
            long start = System.currentTimeMillis();
            ModelResponse response = provider.call(request);
            response.setLatencyMillis(System.currentTimeMillis() - start);

            // 熔断恢复
            if (provider.getHealth() == ProviderHealth.DEGRADED && 
                response.getLatencyMillis() < 5000) {
                // 延迟恢复正常，可以考虑重置状态（通过事件）
            }

            return response;
        } catch (RateLimitException e) {
            // 被限流，尝试备用Provider
            log.warn("Provider {} rate limited for model {}", 
                provider.getName(), request.getModel());

            if (!alternates.isEmpty() && config.fallbackEnabled()) {
                List<ModelProvider> remaining = alternates.stream()
                    .filter(p -> p != provider)
                    .toList();
                if (!remaining.isEmpty()) {
                    return callWithCircuitBreaker(remaining.get(0), request, remaining);
                }
            }
            throw e;
        } catch (ModelException e) {
            log.error("Provider {} failed for model {}: {}", 
                provider.getName(), request.getModel(), e.getMessage());

            // 降级到下一个Provider
            if (!alternates.isEmpty() && config.fallbackEnabled()) {
                List<ModelProvider> remaining = alternates.stream()
                    .filter(p -> p != provider)
                    .toList();
                if (!remaining.isEmpty()) {
                    return callWithCircuitBreaker(remaining.get(0), request, remaining);
                }
            }
            throw e;
        }
    }

    /** 降级到预配置的fallback模型 */
    private ModelResponse tryFallback(ModelRequest request) {
        for (String fallbackModel : config.fallbackModels()) {
            List<ModelProvider> candidates = findProviders(fallbackModel);
            if (!candidates.isEmpty()) {
                log.info("Falling back to model: {}", fallbackModel);
                ModelProvider provider = selectProvider(candidates);
                try {
                    return provider.call(request);
                } catch (Exception e) {
                    log.warn("Fallback model {} also failed: {}", fallbackModel, e.getMessage());
                }
            }
        }
        throw new ModelNotFoundException(
            "No provider found and all fallbacks failed for: " + request.getModel());
    }
}
```

---

## 4. 各Provider实现

### 4.1 DashScopeModelProvider（通义千问）

```java
package com.agentflow.model.provider;

@Component
@ConditionalOnClass(DashScopeChatModel.class)
public class DashScopeModelProvider implements ModelProvider {

    private final DashScopeChatModel chatModel;
    private final ObjectMapper objectMapper;

    private static final Set<String> SUPPORTED_MODELS = Set.of(
        "qwen-turbo", "qwen-plus", "qwen-max",
        "qwen-max-longcontext", "qwen-vl-plus", "qwen-vl-max",
        "qwen2.5-72b-instruct", "qwen2.5-32b-instruct", "qwen2.5-7b-instruct",
        "qwen2.5-14b-instruct", "qwen2.5-1.5b-instruct", "qwen2.5-0.5b-instruct",
        "qwq-32b-preview",
        "qwen3-235b-a22b"
    );

    @Override
    public String getName() { return "dashscope"; }

    @Override
    public boolean supports(String modelName) {
        return modelName.startsWith("qwen") || 
               modelName.startsWith("dashscope:") ||
               SUPPORTED_MODELS.contains(modelName);
    }

    @Override
    public ModelResponse call(ModelRequest request) {
        String modelName = normalizeModelName(request.getModel());

        // 构建Spring AI Prompt
        Prompt prompt = new Prompt(
            request.getMessages().stream()
                .map(this::toSpringAiMessage)
                .toList(),
            DashScopeChatOptions.builder()
                .withModel(modelName)
                .withTemperature(getDoubleParam(request, "temperature", 0.7))
                .withMaxToken(getIntParam(request, "max_tokens", 2000))
                .withTopP(getDoubleParam(request, "top_p", 0.8))
                .build()
        );

        ChatResponse chatResponse = chatModel.call(prompt);
        return toModelResponse(chatResponse, request.getRequestId());
    }

    private Message toSpringAiMessage(Message msg) {
        return switch (msg.getRole()) {
            case SYSTEM -> new SystemMessage(msg.getContent());
            case USER -> new UserMessage(msg.getContent());
            case ASSISTANT -> new AssistantMessage(msg.getContent());
            case TOOL -> new ToolResponseMessage(
                msg.getMetadata().getOrDefault("tool_call_id", "").toString(),
                msg.getMetadata().getOrDefault("tool_name", "").toString(),
                msg.getContent()
            );
        };
    }

    private ModelResponse toModelResponse(ChatResponse response, String requestId) {
        Generation generation = response.getResult();
        ChatCompletionMetadata metadata = generation.getMetadata();

        return ModelResponse.builder()
            .content(generation.getOutput().getContent())
            .finishReason(metadata != null ? metadata.getFinishReason() : "stop")
            .tokenUsage(new TokenUsage(
                metadata != null ? (long) metadata.getUsage().getPromptTokens() : 0,
                metadata != null ? (long) metadata.getUsage().getGenerationTokens() : 0,
                metadata != null ? (long) metadata.getUsage().getTotalTokens() : 0,
                0, 0
            ))
            .requestId(requestId)
            .build();
    }

    private String normalizeModelName(String name) {
        return name.replace("dashscope:", "");
    }

    @Override
    public List<ModelInfo> getSupportedModels() {
        return List.of(
            new ModelInfo("qwen-turbo", "dashscope", 131072, 8192, true, true, false, 
                new BigDecimal("0.002"), new BigDecimal("0.006")),
            new ModelInfo("qwen-plus", "dashscope", 131072, 8192, true, true, false,
                new BigDecimal("0.008"), new BigDecimal("0.02")),
            new ModelInfo("qwen-max", "dashscope", 32768, 8192, true, true, false,
                new BigDecimal("0.02"), new BigDecimal("0.06"))
        );
    }
}
```

### 4.2 OpenAIModelProvider

```java
@Component
@ConditionalOnClass(OpenAiChatModel.class)
public class OpenAIModelProvider implements ModelProvider {

    private final OpenAiChatModel chatModel;

    private static final Set<String> SUPPORTED_PREFIXES = Set.of(
        "gpt-", "o1-", "o3-", "openai:"
    );

    @Override
    public String getName() { return "openai"; }

    @Override
    public boolean supports(String modelName) {
        return SUPPORTED_PREFIXES.stream().anyMatch(modelName::startsWith);
    }

    @Override
    public ModelResponse call(ModelRequest request) {
        OpenAiChatOptions options = OpenAiChatOptions.builder()
            .withModel(request.getModel().replace("openai:", ""))
            .withTemperature(getDoubleParam(request, "temperature", 0.7))
            .withMaxTokens(getIntParam(request, "max_tokens", 4096))
            .withFunctions(convertToolDefinitions(request.getTools()))
            .build();

        Prompt prompt = new Prompt(
            request.getMessages().stream().map(this::toSpringAiMessage).toList(),
            options
        );

        ChatResponse response = chatModel.call(prompt);
        return toModelResponse(response, request);
    }
}
```

### 4.3 OllamaModelProvider（本地模型）

```java
@Component
@ConditionalOnClass(OllamaChatModel.class)
public class OllamaModelProvider implements ModelProvider, StreamingModelProvider {

    private final OllamaChatModel chatModel;
    private final OllamaApi ollamaApi;

    @Override
    public String getName() { return "ollama"; }

    @Override
    public boolean supports(String modelName) {
        return modelName.startsWith("ollama:");
    }

    @Override
    public ModelResponse call(ModelRequest request) {
        String model = request.getModel().replace("ollama:", "");

        OllamaOptions options = OllamaOptions.create()
            .withModel(model)
            .withTemperature(getFloatParam(request, "temperature", 0.7f))
            .withNumPredict(getIntParam(request, "max_tokens", 2048));

        Prompt prompt = new Prompt(
            request.getMessages().stream().map(this::toSpringAiMessage).toList(),
            options
        );

        ChatResponse response = chatModel.call(prompt);
        return toModelResponse(response, request);
    }

    @Override
    public Flux<ModelChunk> stream(ModelRequest request) {
        String model = request.getModel().replace("ollama:", "");

        OllamaOptions options = OllamaOptions.create()
            .withModel(model);

        Prompt prompt = new Prompt(
            request.getMessages().stream().map(this::toSpringAiMessage).toList(),
            options
        );

        return chatModel.stream(prompt)
            .map(chunk -> new ModelChunk(
                chunk.getResult().getOutput().getContent(),
                chunk.getResult().getMetadata().getFinishReason() != null,
                extractTokenUsage(chunk),
                chunk.getResult().getMetadata().getFinishReason(),
                Map.of()
            ));
    }

    @Override
    public int getPriority() {
        return -10;  // 本地模型优先级低于云端（可作为兜底）
    }
}
```

---

## 5. 高级特性

### 5.1 限流管理器

```java
@Component
public class ModelRateLimiter {

    private final Map<String, RateLimiter> limiters = new ConcurrentHashMap<>();

    /** 按模型配置限流 */
    public record ModelRateLimit(
        String modelName,
        int requestsPerMinute,   // RPM
        int tokensPerMinute,     // TPM
        int maxConcurrent        // 最大并发
    ) {}

    public void configure(ModelRateLimit limit) {
        limiters.put(limit.modelName(), RateLimiter.create(limit.requestsPerMinute() / 60.0));
    }

    /** 获取令牌（阻塞直到获取成功或超时） */
    public boolean tryAcquire(String modelName, Duration timeout) {
        RateLimiter limiter = limiters.get(modelName);
        if (limiter == null) return true;  // 无限流配置

        try {
            return limiter.tryAcquire(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** 获取令牌（非阻塞） */
    public boolean tryAcquire(String modelName) {
        RateLimiter limiter = limiters.get(modelName);
        return limiter == null || limiter.tryAcquire();
    }
}
```

### 5.2 响应缓存

```java
@Component
public class ModelResponseCache {

    private final Cache<String, ModelResponse> cache;

    public ModelResponseCache() {
        this.cache = Caffeine.newBuilder()
            .maximumSize(10_000)
            .expireAfterWrite(Duration.ofHours(1))
            .recordStats()
            .build();
    }

    /**
     * 生成缓存Key
     * 包含模型名、消息内容、工具列表、参数的哈希
     */
    public String generateCacheKey(ModelRequest request) {
        StringBuilder sb = new StringBuilder();
        sb.append(request.getModel()).append("|");
        sb.append(request.getToolChoice()).append("|");

        // 消息内容哈希
        for (Message msg : request.getMessages()) {
            sb.append(msg.getContent().hashCode());
        }

        // 参数哈希
        if (request.getParameters() != null) {
            sb.append(request.getParameters().hashCode());
        }

        return DigestUtils.sha256Hex(sb.toString());
    }

    public Optional<ModelResponse> get(String key) {
        return Optional.ofNullable(cache.getIfPresent(key));
    }

    public void put(String key, ModelResponse response) {
        cache.put(key, response);
    }

    public CacheStats getStats() {
        return cache.stats();
    }
}
```

### 5.3 重试管理器

```java
@Component
public class ModelRetryManager {

    /**
     * 指数退避重试
     */
    public ModelResponse executeWithRetry(ModelRequest request, ModelProvider provider) {
        ModelRequest.RetryConfig retryConfig = request.getRetryConfig();
        if (retryConfig == null) {
            retryConfig = ModelRequest.RetryConfig.defaults();
        }

        Duration backoff = retryConfig.initialBackoff();
        Exception lastException = null;

        for (int attempt = 0; attempt <= retryConfig.maxRetries(); attempt++) {
            try {
                return provider.call(request);
            } catch (RateLimitException e) {
                lastException = e;
                if (attempt < retryConfig.maxRetries()) {
                    log.warn("Rate limited, backing off {}ms (attempt {}/{})",
                        backoff.toMillis(), attempt + 1, retryConfig.maxRetries());
                    try {
                        Thread.sleep(backoff.toMillis());
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw new ModelException("Retry interrupted", ie);
                    }
                    backoff = Duration.ofMillis(
                        (long) (backoff.toMillis() * retryConfig.backoffMultiplier()));
                    backoff = backoff.compareTo(retryConfig.maxBackoff()) > 0 
                        ? retryConfig.maxBackoff() : backoff;
                }
            } catch (ModelTimeoutException e) {
                lastException = e;
                if (attempt < retryConfig.maxRetries()) {
                    log.warn("Model timeout, retrying (attempt {}/{})", 
                        attempt + 1, retryConfig.maxRetries());
                }
            }
        }

        throw new ModelException("Max retries exceeded", lastException);
    }
}
```

---

## 6. Token管理与成本估算

```java
@Component
public class TokenCostManager {

    private final Map<String, ModelInfo> modelRegistry = new ConcurrentHashMap<>();

    /**
     * 注册模型信息和定价
     */
    public void registerModel(ModelInfo info) {
        modelRegistry.put(info.name(), info);
    }

    /**
     * 估算请求Token数（发前检查）
     */
    public TokenEstimate estimate(ModelRequest request) {
        ModelInfo info = modelRegistry.get(request.getModel());
        if (info == null) {
            return new TokenEstimate(-1, -1, false, "Unknown model");
        }

        long estimatedInput = estimateInputTokens(request.getMessages());
        long estimatedTools = estimateToolTokens(request.getTools());

        long totalEstimate = estimatedInput + estimatedTools;

        boolean withinContext = totalEstimate <= info.contextWindow();

        return new TokenEstimate(
            totalEstimate,
            info.contextWindow() - totalEstimate,  // 剩余额度
            withinContext,
            withinContext ? null : String.format(
                "Estimated %d tokens exceeds context window of %d", 
                totalEstimate, info.contextWindow())
        );
    }

    /**
     * 按Token估算费用
     */
    public BigDecimal estimateCost(ModelRequest request, TokenUsage usage) {
        ModelInfo info = modelRegistry.get(request.getModel());
        if (info == null) return BigDecimal.ZERO;

        return info.pricePer1KInputTokens()
            .multiply(BigDecimal.valueOf(usage.getInputTokens() / 1000.0))
            .add(info.pricePer1KOutputTokens()
            .multiply(BigDecimal.valueOf(usage.getOutputTokens() / 1000.0)));
    }

    public record TokenEstimate(
        long estimatedTokens,
        long remainingTokens,
        boolean withinContextWindow,
        String warning
    ) {}
}
```

---

## 7. 模型配置

```java
@ConfigurationProperties(prefix = "agentflow.model")
public record ModelProperties(

    /** 默认模型 */
    String defaultModel = "qwen-turbo",

    /** 模型路由策略 */
    ModelRouter.LoadBalanceStrategy loadBalanceStrategy = 
        ModelRouter.LoadBalanceStrategy.PRIORITY,

    /** 是否启用降级 */
    boolean fallbackEnabled = true,

    /** 降级模型链 */
    List<String> fallbackModels = List.of("qwen-turbo", "gpt-3.5-turbo"),

    /** 限流配置 */
    Map<String, RateLimitConfig> rateLimits = Map.of(),

    /** 重试配置 */
    RetryConfig retry = new RetryConfig(3, 1000L, 2.0, 30000L)

) {
    public record RateLimitConfig(int rpm, int tpm, int maxConcurrent) {}
    public record RetryConfig(int maxRetries, long initialBackoffMs, 
                               double backoffMultiplier, long maxBackoffMs) {}
}
```

### application.yml

```yaml
agentflow:
  model:
    default-model: qwen-plus
    load-balance-strategy: priority
    fallback-enabled: true
    fallback-models:
      - qwen-turbo
      - gpt-4o-mini
    rate-limits:
      qwen-plus:
        rpm: 100
        tpm: 500000
        max-concurrent: 10
      gpt-4o:
        rpm: 500
        tpm: 1000000
        max-concurrent: 50
    retry:
      max-retries: 3
      initial-backoff-ms: 1000
      backoff-multiplier: 2.0
      max-backoff-ms: 30000
```
