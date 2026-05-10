package com.agentflow.core;

import com.agentflow.core.context.AgentContext;
import com.agentflow.core.event.AgentEvent;
import com.agentflow.core.exception.AgentDefinitionException;
import com.agentflow.core.message.AgentResponse;
import com.agentflow.core.message.Message;
import com.agentflow.core.message.TokenUsage;
import com.agentflow.memory.Memory;
import com.agentflow.model.ModelProvider;
import com.agentflow.reasoning.ReasoningLoop;
import com.agentflow.reasoning.ReasoningResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeansException;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public abstract class AgentTemplate implements Agent, ApplicationContextAware {

    private static final Logger log = LoggerFactory.getLogger(AgentTemplate.class);

    protected final AgentMetadata metadata;
    protected ReasoningLoop reasoningLoop;
    protected ModelProvider modelProvider;
    protected ApplicationContext applicationContext;

    protected AgentTemplate() {
        com.agentflow.core.annotation.Agent annotation = this.getClass().getAnnotation(com.agentflow.core.annotation.Agent.class);
        if (annotation == null) {
            throw new AgentDefinitionException(
                "Agent class must be annotated with @Agent: " + this.getClass().getName());
        }
        this.metadata = AgentMetadata.fromAnnotation(annotation, this.getClass());
    }

    private boolean initialized = false;

    @Override
    public void setApplicationContext(ApplicationContext ctx) throws BeansException {
        this.applicationContext = ctx;
    }

    private synchronized void ensureInitialized() {
        if (!initialized) {
            this.reasoningLoop = resolveReasoningLoop(applicationContext);
            this.modelProvider = resolveModelProvider(applicationContext);
            initialized = true;
        }
    }

    @Override
    public AgentMetadata getMetadata() {
        return metadata;
    }

    @Override
    public AgentResponse receive(AgentContext context, Message message) {
        ensureInitialized();
        long startTime = System.currentTimeMillis();
        try {
            Message processed = preProcess(context, message);
            if (context.getMemory() != null) {
                context.getMemory().saveInput(context, processed);
            }

            ReasoningResult reasoningResult = reasoningLoop.execute(
                context, processed, getTools()
            );

            AgentResponse response = postProcess(context, reasoningResult);
            if (context.getMemory() != null) {
                context.getMemory().saveOutput(context, response);
            }

            publishAgentEvent(context, response, System.currentTimeMillis() - startTime);
            return response;
        } catch (Exception e) {
            return handleError(context, message, e);
        }
    }

    protected Message preProcess(AgentContext context, Message message) {
        return message;
    }

    protected AgentResponse postProcess(AgentContext context, ReasoningResult result) {
        if (result.isSuccess()) {
            return AgentResponse.finalAnswer(result.getFinalAnswer(), result.getTotalTokenUsage());
        }
        return AgentResponse.error(result.getErrorMessage());
    }

    protected AgentResponse handleError(AgentContext context, Message message, Exception e) {
        log.error("Agent {} execution failed: {}", metadata.name(), e.getMessage(), e);
        publishErrorEvent(context, e);
        return AgentResponse.error("Agent execution failed: " + e.getMessage());
    }

    @Override
    public List<ToolDefinition> getTools() {
        List<ToolDefinition> tools = new ArrayList<>();
        for (Method method : this.getClass().getMethods()) {
            com.agentflow.core.annotation.Tool toolAnnotation =
                method.getAnnotation(com.agentflow.core.annotation.Tool.class);
            if (toolAnnotation != null) {
                tools.add(ToolDefinition.fromMethod(method, toolAnnotation, this));
            }
        }
        return Collections.unmodifiableList(tools);
    }

    private ReasoningLoop resolveReasoningLoop(ApplicationContext ctx) {
        return ctx.getBeansOfType(ReasoningLoop.class).values().stream()
            .filter(loop -> loop.getMode() == metadata.reasoningMode())
            .findFirst()
            .orElseThrow(() -> new AgentDefinitionException(
                "No ReasoningLoop found for mode: " + metadata.reasoningMode()));
    }

    private ModelProvider resolveModelProvider(ApplicationContext ctx) {
        if (metadata.model().isEmpty()) {
            try {
                return ctx.getBean(ModelProvider.class);
            } catch (Exception e) {
                return null;
            }
        }
        return ctx.getBeansOfType(ModelProvider.class).values().stream()
            .filter(p -> p.supports(metadata.model()))
            .findFirst()
            .orElse(null);
    }

    private void publishAgentEvent(AgentContext ctx, AgentResponse resp, long durationMs) {
        if (applicationContext != null) {
            try {
                AgentEvent event = AgentEvent.completed(ctx.getAgentId(), ctx.getSessionId(),
                    metadata.name(), durationMs, resp);
                applicationContext.publishEvent(event);
            } catch (Exception ignored) {}
        }
    }

    private void publishErrorEvent(AgentContext ctx, Exception e) {
        if (applicationContext != null) {
            try {
                AgentEvent event = AgentEvent.failed(ctx.getAgentId(), ctx.getSessionId(),
                    metadata.name(), e);
                applicationContext.publishEvent(event);
            } catch (Exception ignored) {}
        }
    }
}
