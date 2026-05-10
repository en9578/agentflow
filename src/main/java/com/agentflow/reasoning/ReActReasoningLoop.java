package com.agentflow.reasoning;

import com.agentflow.core.ToolDefinition;
import com.agentflow.core.annotation.ReasoningMode;
import com.agentflow.core.context.AgentContext;
import com.agentflow.core.message.*;
import com.agentflow.model.ModelRequest;
import com.agentflow.model.ModelResponse;
import com.agentflow.model.ModelRouter;
import com.agentflow.tool.ToolExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.stream.Collectors;

public class ReActReasoningLoop implements ReasoningLoop {

    private static final Logger log = LoggerFactory.getLogger(ReActReasoningLoop.class);

    private final ModelRouter modelRouter;
    private final ToolExecutor toolExecutor;
    private final ReActConfig config;

    public record ReActConfig(
        int maxIterations, long stepTimeoutMillis, boolean allowParallelTools,
        String systemPrompt, ReActFormat format, boolean includeThoughtInAnswer
    ) {
        public static ReActConfig defaults() {
            return new ReActConfig(15, 60_000, true, null, ReActFormat.NATIVE_FUNCTION_CALL, false);
        }
    }

    public enum ReActFormat {
        XML_TAGS, MARKDOWN, NATIVE_FUNCTION_CALL
    }

    public ReActReasoningLoop(ModelRouter modelRouter, ToolExecutor toolExecutor, ReActConfig config) {
        this.modelRouter = modelRouter;
        this.toolExecutor = toolExecutor;
        this.config = config;
    }

    @Override
    public ReasoningMode getMode() { return ReasoningMode.REACT; }

    @Override
    public ReasoningResult execute(AgentContext context, Message input, List<ToolDefinition> availableTools) {
        long startTime = System.currentTimeMillis();
        List<ReasoningStep> steps = new ArrayList<>();
        TokenUsage totalUsage = TokenUsage.empty();

        List<Message> messages = new ArrayList<>();
        messages.add(buildSystemPrompt(availableTools));
        if (context.getMemory() != null) {
            List<Message> history = context.getMemory().getRecentHistory(context, 20);
            messages.addAll(history);
        }
        messages.add(input);

        for (int iteration = 0; iteration < config.maxIterations(); iteration++) {
            if (Thread.currentThread().isInterrupted()) {
                return forceFinish(messages, steps, totalUsage, startTime, context);
            }

            ModelRequest request = ModelRequest.builder()
                .model(resolveModel(context))
                .messages(new ArrayList<>(messages))
                .tools(availableTools)
                .parameters(Map.of("temperature", 0.1, "max_tokens", 4096))
                .build();

            ModelResponse response;
            try {
                response = modelRouter.route(request);
                if (response.getTokenUsage() != null) {
                    totalUsage = totalUsage.merge(response.getTokenUsage());
                }
            } catch (Exception e) {
                log.error("LLM call failed at iteration {}: {}", iteration, e.getMessage());
                messages.add(Message.system("Error: " + e.getMessage() + ". Please try again."));
                steps.add(ReasoningStep.observation(List.of(
                    ToolResult.failure("llm_call", e.getMessage(), 0))));
                continue;
            }

            String reasoningContent = (String) response.getMetadata().get("reasoning_content");
            messages.add(Message.assistantWithToolCallsAndReasoning(
                response.getContent(), response.getToolCalls(), reasoningContent, null));

            if (response.getToolCalls() == null || response.getToolCalls().isEmpty()) {
                steps.add(ReasoningStep.finalAnswer(response.getContent(), response.getTokenUsage()));
                return ReasoningResult.success(steps, response.getContent(),
                    totalUsage, iteration + 1, System.currentTimeMillis() - startTime);
            }

            steps.add(ReasoningStep.action(response.getToolCalls()));

            List<ToolResult> results = new ArrayList<>();
            for (ToolCall toolCall : response.getToolCalls()) {
                long toolStart = System.currentTimeMillis();
                try {
                    String result = toolExecutor.execute(toolCall, availableTools, context);
                    results.add(ToolResult.success(toolCall.id(), result,
                        System.currentTimeMillis() - toolStart));
                    messages.add(Message.toolResultWithCallId(toolCall.id(), toolCall.functionName(), result));
                } catch (Exception e) {
                    results.add(ToolResult.failure(toolCall.id(), e.getMessage(),
                        System.currentTimeMillis() - toolStart));
                    messages.add(Message.toolResultWithCallId(toolCall.id(), toolCall.functionName(),
                        "Error: " + e.getMessage()));
                }
            }

            steps.add(ReasoningStep.observation(results));
        }

        return forceFinish(messages, steps, totalUsage, startTime, context);
    }

    private ReasoningResult forceFinish(List<Message> messages, List<ReasoningStep> steps,
                                         TokenUsage totalUsage, long startTime, AgentContext context) {
        log.warn("ReAct loop reached max iterations, forcing final answer");
        messages.add(Message.system(
            "MAX ITERATIONS REACHED. You MUST provide your final answer now. Do NOT call any more tools."));

        ModelRequest finalRequest = ModelRequest.builder()
            .model(resolveModel(context))
            .messages(messages)
            .parameters(Map.of("temperature", 0.1))
            .build();

        try {
            ModelResponse finalResponse = modelRouter.route(finalRequest);
            if (finalResponse.getTokenUsage() != null) {
                totalUsage = totalUsage.merge(finalResponse.getTokenUsage());
            }
            steps.add(ReasoningStep.finalAnswer(finalResponse.getContent(), finalResponse.getTokenUsage()));
            return ReasoningResult.success(steps, finalResponse.getContent(), totalUsage,
                config.maxIterations(), System.currentTimeMillis() - startTime);
        } catch (Exception e) {
            return ReasoningResult.error("Failed to generate final answer: " + e.getMessage(), steps);
        }
    }

    private Message buildSystemPrompt(List<ToolDefinition> tools) {
        if (config.systemPrompt() != null && !config.systemPrompt().isEmpty()) {
            return Message.system(config.systemPrompt());
        }

        StringBuilder sb = new StringBuilder();
        sb.append("You are a helpful AI assistant that uses the ReAct framework.\n\n");
        sb.append("Follow this structure:\n");
        sb.append("1. Thought: Analyze the question and decide your next action.\n");
        sb.append("2. Action: Call a tool if needed.\n");
        sb.append("3. Observation: Wait for the tool result.\n");
        sb.append("4. (Repeat as needed)\n");
        sb.append("5. Final Answer: Provide the final answer.\n\n");

        if (!tools.isEmpty()) {
            sb.append("## Available Tools\n");
            for (ToolDefinition tool : tools) {
                sb.append("- **").append(tool.getName()).append("**: ")
                  .append(tool.getDescription()).append("\n");
            }
        }

        return Message.system(sb.toString());
    }

    private String resolveModel(AgentContext context) {
        if (context.getModel() != null && !context.getModel().isEmpty()) {
            return context.getModel();
        }
        List<String> available = modelRouter.getAvailableModels();
        return available.isEmpty() ? "mock-model" : available.get(0);
    }
}