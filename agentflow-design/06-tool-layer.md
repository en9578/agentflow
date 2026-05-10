# AgentFlow 工具层与MCP集成详细设计

> **模块**: `com.agentflow.tool` — Tool Registry、Tool Executor、MCP Protocol

---

## 1. 工具层架构

```
┌──────────────────────────────────────────────────────────────┐
│                      Tool Layer                               │
├──────────────────────────────────────────────────────────────┤
│                                                              │
│  ┌──────────────────────────────────────────────────────┐    │
│  │               ToolRegistry                            │    │
│  │  统一管理所有Agent的工具，支持按名称/标签/Agent搜索    │    │
│  └──────────────────────┬───────────────────────────────┘    │
│                         │                                     │
│          ┌──────────────┼──────────────┬──────────────┐      │
│          ▼              ▼              ▼              ▼      │
│  ┌──────────────┐┌──────────────┐┌──────────────┐┌────────┐ │
│  │ @Tool Anno-  ││  MCP Server  ││  HTTP API    ││ Custom │ │
│  │ tation Tools ││    Tools     ││    Tools     ││  SPI   │ │
│  └──────┬───────┘└──────┬───────┘└──────┬───────┘└───┬────┘ │
│         │               │               │             │      │
│         └───────────────┼───────────────┼─────────────┘      │
│                         │               │                     │
│                         ▼               ▼                     │
│  ┌──────────────────────────────────────────────────────┐    │
│  │               ToolExecutor                            │    │
│  │  统一工具执行入口，含超时/重试/安全沙箱               │    │
│  └──────────────────────────────────────────────────────┘    │
│                                                              │
│  ┌──────────────────────────────────────────────────────┐    │
│  │            Tool Security Layer                         │    │
│  │  ┌──────────┐ ┌──────────┐ ┌──────────┐ ┌──────────┐│    │
│  │  │Permission│ │RateLimit │ │Sandbox   │ │Result    ││    │
│  │  │Checker   │ │Control   │ │Executor  │ │Validator ││    │
│  │  └──────────┘ └──────────┘ └──────────┘ └──────────┘│    │
│  └──────────────────────────────────────────────────────┘    │
│                                                              │
└──────────────────────────────────────────────────────────────┘
```

---

## 2. ToolExecutor 核心实现

```java
package com.agentflow.tool;

@Component
@Slf4j
public class ToolExecutor {

    private final ToolRegistry toolRegistry;
    private final ExecutorService executorService;
    private final ToolSecurityManager securityManager;
    private final MeterRegistry meterRegistry;

    /**
     * 执行单个工具调用
     */
    public String execute(ToolCall toolCall, List<ToolDefinition> availableTools) {
        return execute(toolCall, availableTools, null);
    }

    /**
     * 执行单个工具调用（带Agent上下文）
     */
    public String execute(ToolCall toolCall, List<ToolDefinition> availableTools, 
                           AgentContext context) {
        long startTime = System.currentTimeMillis();

        // 1. 查找工具定义
        ToolDefinition toolDef = availableTools.stream()
            .filter(t -> t.getName().equals(toolCall.functionName()))
            .findFirst()
            .orElseThrow(() -> new ToolExecutionException(
                "Tool not found: " + toolCall.functionName()));

        // 2. 安全检查
        securityManager.checkPermission(toolDef, context);

        // 3. 解析参数
        Object[] args = resolveArguments(toolDef, toolCall.arguments());

        try {
            // 4. 执行（带超时和沙箱）
            ToolExecutionConfig execConfig = new ToolExecutionConfig(
                toolDef.getTimeoutMillis(),
                toolDef.getErrorStrategy()
            );

            String result = executeWithTimeout(toolDef, args, execConfig);

            // 5. 记录指标
            long duration = System.currentTimeMillis() - startTime;
            meterRegistry.timer("tool.execution", 
                "tool", toolCall.functionName(),
                "result", "success")
                .record(duration, TimeUnit.MILLISECONDS);

            // 6. 结果校验
            securityManager.validateResult(toolDef, result);

            return result;
        } catch (Exception e) {
            meterRegistry.counter("tool.execution",
                "tool", toolCall.functionName(),
                "result", "error",
                "error_type", e.getClass().getSimpleName())
                .increment();

            return handleToolError(toolDef, e);
        }
    }

    /**
     * 批量执行工具（支持并行）
     */
    public List<ToolResult> executeBatch(List<ToolCall> calls, 
                                          List<ToolDefinition> tools,
                                          boolean parallel) {
        if (!parallel || calls.size() == 1) {
            return executeSequential(calls, tools);
        }
        return executeParallel(calls, tools);
    }

    private List<ToolResult> executeSequential(List<ToolCall> calls, 
                                                List<ToolDefinition> tools) {
        return calls.stream().map(call -> {
            long start = System.currentTimeMillis();
            try {
                String result = execute(call, tools);
                return ToolResult.success(call.id(), result, 
                    System.currentTimeMillis() - start);
            } catch (Exception e) {
                return ToolResult.failure(call.id(), e.getMessage(), 
                    System.currentTimeMillis() - start);
            }
        }).collect(Collectors.toList());
    }

    private List<ToolResult> executeParallel(List<ToolCall> calls, 
                                              List<ToolDefinition> tools) {
        List<CompletableFuture<ToolResult>> futures = calls.stream()
            .map(call -> CompletableFuture.supplyAsync(() -> {
                long start = System.currentTimeMillis();
                try {
                    String result = execute(call, tools);
                    return ToolResult.success(call.id(), result,
                        System.currentTimeMillis() - start);
                } catch (Exception e) {
                    return ToolResult.failure(call.id(), e.getMessage(),
                        System.currentTimeMillis() - start);
                }
            }, executorService))
            .toList();

        return futures.stream()
            .map(CompletableFuture::join)
            .collect(Collectors.toList());
    }

    /** 带超时的执行 */
    private String executeWithTimeout(ToolDefinition toolDef, Object[] args,
                                       ToolExecutionConfig config) throws Exception {
        if (config.timeoutMillis() <= 0) {
            return invokeTool(toolDef, args);
        }

        CompletableFuture<String> future = CompletableFuture.supplyAsync(() -> {
            try {
                return invokeTool(toolDef, args);
            } catch (Exception e) {
                throw new CompletionException(e);
            }
        }, executorService);

        try {
            return future.get(config.timeoutMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new ToolExecutionException(
                "Tool timeout after " + config.timeoutMillis() + "ms: " + toolDef.getName());
        }
    }

    /** 实际调用工具方法 */
    private String invokeTool(ToolDefinition toolDef, Object[] args) throws Exception {
        Method method = toolDef.getMethod();
        method.setAccessible(true);
        Object result = method.invoke(toolDef.getTargetInstance(), args);

        if (result == null) return "Tool executed successfully (no return value)";
        if (result instanceof String) return (String) result;
        return new ObjectMapper().writeValueAsString(result);  // 自动序列化
    }

    /** 解析参数：将LLM传来的JSON参数转换为Java方法参数 */
    private Object[] resolveArguments(ToolDefinition toolDef, Map<String, Object> rawArgs) {
        List<ParameterDefinition> params = toolDef.getParameters();
        Object[] result = new Object[params.size()];

        for (int i = 0; i < params.size(); i++) {
            ParameterDefinition param = params.get(i);
            Object rawValue = rawArgs.get(param.name());

            if (rawValue == null && param.required()) {
                throw new ToolExecutionException(
                    "Missing required parameter: " + param.name() + 
                    " for tool: " + toolDef.getName());
            }

            result[i] = convertValue(rawValue, param);
        }

        return result;
    }

    /** 类型转换 */
    private Object convertValue(Object value, ParameterDefinition param) {
        if (value == null) {
            // 使用默认值
            if (!param.defaultValue().isEmpty()) {
                return parseDefaultValue(param.defaultValue(), param.type());
            }
            return null;
        }

        return switch (param.type()) {
            case STRING -> value.toString();
            case NUMBER -> {
                if (value instanceof Number n) yield n;
                yield Double.parseDouble(value.toString());
            }
            case BOOLEAN -> {
                if (value instanceof Boolean b) yield b;
                yield Boolean.parseBoolean(value.toString());
            }
            case ARRAY -> {
                if (value instanceof List<?> list) {
                    // 目前List可以传递给List参数
                    yield list;
                }
                yield new ObjectMapper().convertValue(value, List.class);
            }
            case OBJECT -> {
                if (value instanceof Map<?,?> m) yield m;
                yield value;  // 保持原始类型
            }
        };
    }

    /** 错误处理 */
    private String handleToolError(ToolDefinition toolDef, Exception error) {
        return switch (toolDef.getErrorStrategy()) {
            case THROW -> throw new ToolExecutionException(
                "Tool execution failed: " + toolDef.getName(), error);
            case RETURN_ERROR -> "Error executing tool " + toolDef.getName() + 
                ": " + error.getMessage() + ". Please check your input and try again.";
            case RETRY -> {
                // 已在executeWithTimeout中处理
                throw new ToolExecutionException("Tool retries exhausted: " + 
                    toolDef.getName(), error);
            }
            case SKIP -> "Tool " + toolDef.getName() + " was skipped due to error: " + 
                error.getMessage();
        };
    }
}

record ToolExecutionConfig(long timeoutMillis, ToolErrorStrategy errorStrategy) {}
```

---

## 3. 工具安全层

```java
package com.agentflow.tool.security;

@Component
public class ToolSecurityManager {

    private final List<PermissionChecker> checkers;
    private final List<ResultValidator> validators;

    /**
     * 执行前权限检查
     */
    public void checkPermission(ToolDefinition tool, AgentContext context) {
        for (PermissionChecker checker : checkers) {
            if (!checker.check(tool, context)) {
                throw new ToolExecutionException(
                    "Permission denied for tool: " + tool.getName() + 
                    " by checker: " + checker.getClass().getSimpleName());
            }
        }
    }

    /**
     * 执行后结果校验
     */
    public void validateResult(ToolDefinition tool, String result) {
        for (ResultValidator validator : validators) {
            ValidationResult vr = validator.validate(tool, result);
            if (!vr.valid()) {
                // 默认策略：对LLM隐藏敏感信息
                throw new ToolExecutionException(
                    "Tool result validation failed: " + vr.reason());
            }
        }
    }
}

/** 权限检查器SPI */
public interface PermissionChecker {
    boolean check(ToolDefinition tool, AgentContext context);
}

/** 结果校验器SPI */
public interface ResultValidator {
    ValidationResult validate(ToolDefinition tool, String result);
}

public record ValidationResult(boolean valid, String reason) {
    public static ValidationResult ok() { return new ValidationResult(true, null); }
    public static ValidationResult reject(String reason) { 
        return new ValidationResult(false, reason); 
    }
}

/** 内置：敏感信息泄露检测 */
@Component
public class SecretLeakageValidator implements ResultValidator {

    private static final Pattern[] SECRET_PATTERNS = {
        Pattern.compile("sk-[a-zA-Z0-9]{32,}"),        // OpenAI API Key
        Pattern.compile("ghp_[a-zA-Z0-9]{36}"),         // GitHub Token
        Pattern.compile("AKIA[0-9A-Z]{16}"),             // AWS Access Key
        Pattern.compile("-----BEGIN (RSA |EC )?PRIVATE KEY-----")
    };

    @Override
    public ValidationResult validate(ToolDefinition tool, String result) {
        for (Pattern pattern : SECRET_PATTERNS) {
            if (pattern.matcher(result).find()) {
                return ValidationResult.reject(
                    "Result appears to contain secrets matching pattern: " + pattern.pattern());
            }
        }
        return ValidationResult.ok();
    }
}

/** 内置：结果大小限制 */
@Component
public class ResultSizeValidator implements ResultValidator {

    private static final int MAX_RESULT_SIZE = 100_000;  // 100KB

    @Override
    public ValidationResult validate(ToolDefinition tool, String result) {
        if (result != null && result.length() > MAX_RESULT_SIZE) {
            return ValidationResult.reject(
                String.format("Result size %d exceeds maximum %d", result.length(), MAX_RESULT_SIZE));
        }
        return ValidationResult.ok();
    }
}

/** 内置：文件系统访问限制 */
@Component
public class FileSystemPermissionChecker implements PermissionChecker {

    private static final Set<String> ALLOWED_DIRS = Set.of("/tmp", "/var/tmp");

    @Override
    public boolean check(ToolDefinition tool, AgentContext context) {
        // 如果工具标记了 @RestrictedFileAccess，检查路径
        RestrictedFileAccess annotation = 
            tool.getMethod().getAnnotation(RestrictedFileAccess.class);
        if (annotation != null) {
            // 检查工具参数中的路径是否在允许的目录内
            // 具体实现略
        }
        return true;
    }
}
```

---

## 4. MCP 协议集成

### 4.1 MCP 架构

```
┌────────────────────────────────────────────────────────────┐
│                   AgentFlow Framework                       │
│  ┌──────────────────────────────────────────────────────┐  │
│  │                 ToolRegistry                         │  │
│  │  @Tool + MCP + HTTP + Custom SPI → 统一管理          │  │
│  └──────────────────────┬───────────────────────────────┘  │
│                         │                                   │
│  ┌──────────────────────▼───────────────────────────────┐  │
│  │              MCPToolProvider                          │  │
│  │  将MCP Server的工具发现并注册到ToolRegistry          │  │
│  └──────────────────────┬───────────────────────────────┘  │
│                         │                                   │
│          ┌──────────────┼──────────────┐                   │
│          ▼              ▼              ▼                   │
│  ┌──────────────┐┌──────────────┐┌──────────────┐         │
│  │ MCP Server A ││ MCP Server B ││ MCP Server C │         │
│  │ (文件系统)    ││ (数据库)     ││ (API网关)    │         │
│  └──────────────┘└──────────────┘└──────────────┘         │
│                                                             │
│  通信协议：stdio / SSE / HTTP+SSE                           │
└────────────────────────────────────────────────────────────┘
```

### 4.2 MCPToolProvider 实现

```java
package com.agentflow.tool.mcp;

@Component
@Slf4j
public class MCPToolProvider implements ToolDefinitionProvider, InitializingBean {

    private final ToolRegistry toolRegistry;
    private final McpSyncClientManager clientManager;

    /**
     * MCP Client连接配置
     */
    public record McpServerConfig(
        String name,                    // MCP Server逻辑名称
        McpTransport transport,         // 传输方式
        String command,                 // stdio模式：命令
        List<String> args,             // stdio模式：参数
        String url,                     // HTTP模式：URL
        Map<String, String> env,       // 环境变量
        Duration connectTimeout,        // 连接超时
        boolean autoReconnect,          // 自动重连
        List<String> includeTools,     // 包含的工具名（空=全部）
        List<String> excludeTools      // 排除的工具名
    ) {
        public enum McpTransport { STDIO, HTTP_SSE }
    }

    @Override
    public void afterPropertiesSet() {
        // 连接所有配置的MCP Server
        List<McpServerConfig> configs = loadServerConfigs();
        for (McpServerConfig config : configs) {
            connectServer(config);
        }
    }

    /**
     * 连接到MCP Server并注册其工具
     */
    public void connectServer(McpServerConfig config) {
        McpSyncClient client = createClient(config);
        clientManager.register(config.name(), client);

        // 获取Server提供的工具列表
        ListToolsResult toolsResult = client.listTools();
        log.info("MCP Server '{}' provides {} tools", config.name(), 
            toolsResult.tools().size());

        for (Tool mcpTool : toolsResult.tools()) {
            // 过滤
            if (config.includeTools() != null && !config.includeTools().isEmpty()) {
                if (!config.includeTools().contains(mcpTool.name())) continue;
            }
            if (config.excludeTools() != null && config.excludeTools().contains(mcpTool.name())) {
                continue;
            }

            // 转换为框架ToolDefinition并注册
            ToolDefinition toolDef = convertToToolDefinition(config.name(), mcpTool, client);
            toolRegistry.register(config.name(), toolDef);
            log.info("  Registered MCP tool: {}.{}", config.name(), mcpTool.name());
        }
    }

    /**
     * 将MCP Tool转换为框架的ToolDefinition
     */
    private ToolDefinition convertToToolDefinition(String serverName, Tool mcpTool, 
                                                    McpSyncClient client) {
        // 构建MethodHandle（MCP工具通过client.callTool()执行）
        MethodHandle handle = (args) -> {
            Map<String, Object> arguments;
            if (args != null && args.length > 0 && args[0] instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> map = (Map<String, Object>) args[0];
                arguments = map;
            } else {
                arguments = Map.of();
            }

            CallToolResult result = client.callTool(
                new CallToolRequest(mcpTool.name(), arguments));

            return result.content().stream()
                .filter(c -> c instanceof TextContent)
                .map(c -> ((TextContent) c).text())
                .collect(Collectors.joining("\n"));
        };

        // 类型转换
        List<ParameterDefinition> params = new ArrayList<>();
        if (mcpTool.inputSchema() != null) {
            params = convertJsonSchemaToParams(mcpTool.inputSchema());
        }

        return new ToolDefinition(
            serverName + ":" + mcpTool.name(),  // 命名空间前缀
            "[MCP/" + serverName + "] " + (mcpTool.description() != null ? mcpTool.description() : ""),
            params,
            null,    // Method (MCP工具无Java Method)
            handle,  // Target -> MethodHandle
            ToolErrorStrategy.RETURN_ERROR,
            30_000,
            true
        );
    }

    /**
     * 创建MCP Client
     */
    private McpSyncClient createClient(McpServerConfig config) {
        return switch (config.transport()) {
            case STDIO -> {
                McpServerParameters params = McpServerParameters.builder(config.command())
                    .args(config.args() != null ? config.args() : List.of())
                    .env(config.env() != null ? config.env() : Map.of())
                    .build();
                var transport = new StdioClientTransport(params);
                yield McpClient.sync(transport).build();
            }
            case HTTP_SSE -> {
                var transport = new HttpClientSseClientTransport(config.url());
                yield McpClient.sync(transport).build();
            }
        };
    }

    /** MCP JSON Schema → ParameterDefinition */
    private List<ParameterDefinition> convertJsonSchemaToParams(JsonNode schema) {
        List<ParameterDefinition> params = new ArrayList<>();
        JsonNode properties = schema.get("properties");
        JsonNode required = schema.get("required");

        if (properties != null) {
            Iterator<Map.Entry<String, JsonNode>> fields = properties.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                String name = field.getKey();
                JsonNode prop = field.getValue();

                params.add(new ParameterDefinition(
                    name,
                    prop.has("description") ? prop.get("description").asText() : "",
                    mapJsonSchemaType(prop.get("type")),
                    required != null && arrayContains(required, name),
                    prop.has("default") ? prop.get("default").asText() : "",
                    prop.has("enum") ? jsonArrayToStringArray(prop.get("enum")) : new String[0]
                ));
            }
        }

        return params;
    }
}
```

### 4.3 McpSyncClientManager（连接池管理）

```java
@Component
public class McpSyncClientManager {

    private final ConcurrentHashMap<String, McpSyncClient> clients = new ConcurrentHashMap<>();

    public void register(String serverName, McpSyncClient client) {
        clients.put(serverName, client);
        client.initialize();  // 握手
    }

    public McpSyncClient get(String serverName) {
        McpSyncClient client = clients.get(serverName);
        if (client == null) {
            throw new McpException("MCP Server not connected: " + serverName);
        }
        return client;
    }

    public void disconnect(String serverName) {
        McpSyncClient client = clients.remove(serverName);
        if (client != null) {
            client.closeGracefully();
        }
    }

    /** 健康检查 */
    public Map<String, Boolean> healthCheck() {
        Map<String, Boolean> result = new LinkedHashMap<>();
        clients.forEach((name, client) -> {
            try {
                client.ping();
                result.put(name, true);
            } catch (Exception e) {
                result.put(name, false);
            }
        });
        return result;
    }

    @PreDestroy
    public void shutdown() {
        clients.keySet().forEach(this::disconnect);
    }
}
```

### 4.4 MCP配置

```yaml
agentflow:
  mcp:
    servers:
      - name: filesystem
        transport: stdio
        command: npx
        args:
          - "-y"
          - "@modelcontextprotocol/server-filesystem"
          - "/tmp/agentflow-workspace"
        auto-reconnect: true
        connect-timeout: 30s

      - name: postgres
        transport: stdio
        command: npx
        args:
          - "-y" 
          - "@modelcontextprotocol/server-postgres"
          - "postgresql://localhost/mydb"
        env:
          PGHOST: localhost
          PGPORT: "5432"

      - name: web-search
        transport: http-sse
        url: http://localhost:8080/mcp/sse
        include-tools:
          - search_web
          - fetch_page
        exclude-tools: []
```

---

## 5. 工具SPI扩展点

### 5.1 自定义工具来源

```java
/**
 * 实现此接口可注册自定义工具提供方式
 * 例如：从API文档自动生成工具、从数据库存储过程生成工具
 */
public interface ToolDefinitionProvider {

    /** 获取此Provider提供的工具定义 */
    List<ToolDefinition> getToolDefinitions();

    /** Provider名称 */
    String getName();

    /** 刷新工具列表（重新扫描） */
    default void refresh() {}

    /** 是否支持动态添加/删除工具 */
    default boolean supportsDynamicTools() { return false; }
}

/**
 * 从OpenAPI/Swagger文档自动生成工具
 */
@Component
public class OpenAPIToolProvider implements ToolDefinitionProvider {

    private final String openApiSpecUrl;

    @Override
    public List<ToolDefinition> getToolDefinitions() {
        // 1. 拉取OpenAPI spec
        // 2. 解析每个endpoint
        // 3. 生成对应的ToolDefinition（HTTP调用封装）
        // 4. 返回工具列表
        return List.of();
    }
}

/**
 * 从数据库存储过程自动生成工具
 */
@Component
@ConditionalOnClass(DataSource.class)
public class StoredProcedureToolProvider implements ToolDefinitionProvider {

    private final DataSource dataSource;

    @Override
    public List<ToolDefinition> getToolDefinitions() {
        // 扫描数据库中的存储过程，生成对应的工具定义
        return List.of();
    }
}
```

### 5.2 工具增强注解

```java
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface CachedTool {
    /** 缓存TTL（秒） */
    long ttlSeconds() default 300;
}

@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RetryableTool {
    int maxRetries() default 2;
    long backoffMillis() default 500;
}

@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RestrictedFileAccess {
    String[] allowedPaths() default {"/tmp"};
}

@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RequireHumanApproval {
    String reason() default "";
}
```

---

## 6. ToolDefintion 扩展（支持MCP等无Method工具）

更新 `ToolDefinition`：

```java
public class ToolDefinition {

    private final String name;
    private final String description;
    private final List<ParameterDefinition> parameters;
    private final Method method;           // @Tool注解方法（可为null）
    private final Object targetInstance;   // @Tool方法所在实例 或 MethodHandle
    private final ToolErrorStrategy errorStrategy;
    private final long timeoutMillis;
    private final boolean requiresLLMProcessing;

    // MCP/动态工具支持
    private final boolean isDynamic;       // 是否为动态工具（非@Tool注解）
    private final String sourceProvider;   // 来源Provider名称

    /**
     * 执行工具（支持@Tool方法调用和MethodHandle调用）
     */
    public String execute(Object... args) throws Exception {
        if (method != null) {
            return (String) method.invoke(targetInstance, args);
        } else if (targetInstance instanceof MethodHandle handle) {
            return handle.invoke(args);
        }
        throw new UnsupportedOperationException("No executable target for tool: " + name);
    }
}

/**
 * 方法句柄（函数式接口，替代Java反射Method）
 */
@FunctionalInterface
public interface MethodHandle {
    String invoke(Object... args) throws Exception;
}
```
