package com.agentflow.tool;

import com.agentflow.core.ToolDefinition;
import com.agentflow.core.annotation.ToolErrorStrategy;
import com.agentflow.core.context.AgentContext;
import com.agentflow.core.exception.ToolExecutionException;
import com.agentflow.core.message.ToolCall;
import com.agentflow.core.message.ToolResult;
import com.agentflow.core.registry.ToolRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.*;

public class ToolExecutor {

    private static final Logger log = LoggerFactory.getLogger(ToolExecutor.class);

    private final ToolRegistry registry;
    private final ToolSecurityManager securityManager;
    private final ExecutorService executorService;

    public ToolExecutor(ToolRegistry registry, ToolSecurityManager securityManager) {
        this.registry = registry;
        this.securityManager = securityManager;
        this.executorService = Executors.newCachedThreadPool();
    }

    public String execute(ToolCall toolCall, List<ToolDefinition> availableTools, AgentContext context) {
        Optional<ToolDefinition> toolOpt = availableTools.stream()
            .filter(t -> t.getName().equals(toolCall.functionName()))
            .findFirst();

        if (toolOpt.isEmpty()) {
            toolOpt = registry.findByName(toolCall.functionName());
        }

        if (toolOpt.isEmpty()) {
            throw new ToolExecutionException("Tool not found: " + toolCall.functionName());
        }

        ToolDefinition tool = toolOpt.get();

        if (securityManager != null) {
            securityManager.checkPermission(context.getAgentId(), tool.getName());
        }

        Object[] args = resolveArguments(tool, toolCall.arguments());

        try {
            if (tool.getTimeoutMillis() > 0) {
                Future<String> future = executorService.submit(() -> tool.execute(args));
                return future.get(tool.getTimeoutMillis(), TimeUnit.MILLISECONDS);
            }
            return tool.execute(args);
        } catch (TimeoutException e) {
            return handleToolError(tool, new ToolExecutionException(
                "Tool execution timed out: " + tool.getName()));
        } catch (ExecutionException e) {
            return handleToolError(tool, e.getCause() != null ?
                new ToolExecutionException(e.getCause().getMessage(), e.getCause()) :
                new ToolExecutionException(e.getMessage(), e));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ToolExecutionException("Tool execution interrupted: " + tool.getName());
        } catch (Exception e) {
            return handleToolError(tool, new ToolExecutionException(
                "Tool execution failed: " + e.getMessage(), e));
        }
    }

    private Object[] resolveArguments(ToolDefinition tool, java.util.Map<String, Object> arguments) {
        List<com.agentflow.core.ParameterDefinition> params = tool.getParameters();
        Object[] args = new Object[params.size()];
        for (int i = 0; i < params.size(); i++) {
            com.agentflow.core.ParameterDefinition param = params.get(i);
            Object value = arguments != null ? arguments.get(param.name()) : null;
            if (value == null && param.required()) {
                if (!param.defaultValue().isEmpty()) {
                    value = convertValue(param.defaultValue(), param.type());
                } else {
                    throw new ToolExecutionException(
                        "Required parameter missing: " + param.name() + " for tool: " + tool.getName());
                }
            }
            args[i] = value;
        }
        return args;
    }

    private Object convertValue(String value, com.agentflow.core.ParameterType type) {
        return switch (type) {
            case STRING -> value;
            case NUMBER -> {
                try { yield Double.parseDouble(value); }
                catch (NumberFormatException e) { yield 0; }
            }
            case BOOLEAN -> Boolean.parseBoolean(value);
            default -> value;
        };
    }

    private String handleToolError(ToolDefinition tool, ToolExecutionException e) {
        return switch (tool.getErrorStrategy()) {
            case THROW -> { throw e; }
            case RETURN_ERROR -> "Error: " + e.getMessage();
            case RETRY -> {
                log.warn("Tool {} failed, attempting retry: {}", tool.getName(), e.getMessage());
                try {
                    yield tool.execute();
                } catch (Exception retryEx) {
                    yield "Error after retry: " + retryEx.getMessage();
                }
            }
            case SKIP -> {
                log.warn("Tool {} failed, skipping: {}", tool.getName(), e.getMessage());
                yield "Tool execution skipped due to error: " + e.getMessage();
            }
        };
    }
}
