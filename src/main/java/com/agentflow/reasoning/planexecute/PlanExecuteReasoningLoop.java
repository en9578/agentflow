package com.agentflow.reasoning.planexecute;

import com.agentflow.core.ToolDefinition;
import com.agentflow.core.annotation.ReasoningMode;
import com.agentflow.core.context.AgentContext;
import com.agentflow.core.message.*;
import com.agentflow.model.ModelRequest;
import com.agentflow.model.ModelResponse;
import com.agentflow.model.ModelRouter;
import com.agentflow.reasoning.ReasoningLoop;
import com.agentflow.reasoning.ReasoningResult;
import com.agentflow.reasoning.ReasoningStep;
import com.agentflow.tool.ToolExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

public class PlanExecuteReasoningLoop implements ReasoningLoop {

    private static final Logger log = LoggerFactory.getLogger(PlanExecuteReasoningLoop.class);

    private final ModelRouter modelRouter;
    private final ToolExecutor toolExecutor;
    private final PlanExecuteConfig config;

    public record PlanExecuteConfig(
        int maxPlanSteps, int maxReplans, long stepTimeoutMillis, double replanThreshold
    ) {
        public static PlanExecuteConfig defaults() {
            return new PlanExecuteConfig(20, 3, 120_000, 0.7);
        }
    }

    public PlanExecuteReasoningLoop(ModelRouter modelRouter, ToolExecutor toolExecutor, PlanExecuteConfig config) {
        this.modelRouter = modelRouter;
        this.toolExecutor = toolExecutor;
        this.config = config;
    }

    @Override
    public ReasoningMode getMode() { return ReasoningMode.PLAN_EXECUTE; }

    @Override
    public ReasoningResult execute(AgentContext context, Message input, List<ToolDefinition> availableTools) {
        long startTime = System.currentTimeMillis();
        List<ReasoningStep> steps = new ArrayList<>();
        TokenUsage totalUsage = TokenUsage.empty();

        Plan plan = createPlan(context, input, availableTools);
        steps.add(ReasoningStep.thought("Plan: " + plan.summary()));

        List<PlanStepResult> stepResults = new ArrayList<>();
        int replanCount = 0;

        for (int stepIndex = 0; stepIndex < plan.steps().size(); stepIndex++) {
            PlanStep step = plan.steps().get(stepIndex);
            try {
                String stepPrompt = "Execute step: " + step.description();
                ModelRequest request = ModelRequest.builder()
                    .model(resolveModel(context))
                    .messages(List.of(Message.user(stepPrompt)))
                    .tools(availableTools)
                    .build();

                ModelResponse response = modelRouter.route(request);
                if (response.getTokenUsage() != null) {
                    totalUsage = totalUsage.merge(response.getTokenUsage());
                }

                List<ToolResult> toolResults = new ArrayList<>();
                if (response.getToolCalls() != null) {
                    for (ToolCall toolCall : response.getToolCalls()) {
                        try {
                            String result = toolExecutor.execute(toolCall, availableTools, context);
                            toolResults.add(ToolResult.success(toolCall.id(), result, 0));
                        } catch (Exception e) {
                            toolResults.add(ToolResult.failure(toolCall.id(), e.getMessage(), 0));
                        }
                    }
                }

                PlanStepResult result = new PlanStepResult(step.id(), true, response.getContent(),
                    toolResults, response.getTokenUsage());
                stepResults.add(result);
                steps.add(ReasoningStep.action(List.of(
                    ToolCall.of("execute_step_" + step.id(), Map.of("description", step.description())))));

                if (shouldReplan(stepResults, replanCount)) {
                    replanCount++;
                    plan = replan(context, input, plan, stepResults);
                    stepIndex = -1;
                    stepResults.clear();
                }
            } catch (Exception e) {
                PlanStepResult failedResult = new PlanStepResult(step.id(), false,
                    "Failed: " + e.getMessage(), List.of(), null);
                stepResults.add(failedResult);
                if (replanCount < config.maxReplans()) {
                    replanCount++;
                    plan = replan(context, input, plan, stepResults);
                    stepIndex = -1;
                    stepResults.clear();
                }
            }
        }

        String finalAnswer = synthesizeResults(context, input, plan, stepResults);
        steps.add(ReasoningStep.finalAnswer(finalAnswer, totalUsage));
        return ReasoningResult.success(steps, finalAnswer, totalUsage,
            plan.steps().size(), System.currentTimeMillis() - startTime);
    }

    private Plan createPlan(AgentContext context, Message input, List<ToolDefinition> tools) {
        String planningPrompt = String.format(
            "Task: %s\n\nCreate a step-by-step plan. Respond with JSON:\n" +
            "{\"summary\": \"brief description\", \"steps\": [{\"id\": \"step_1\", \"description\": \"...\"}]}",
            input.getContent());

        ModelResponse response = modelRouter.route(ModelRequest.builder()
            .model(resolveModel(context))
            .messages(List.of(Message.user(planningPrompt)))
            .build());

        return new Plan("Auto-generated plan", List.of(
            new PlanStep("step_1", "Analyze the task", ""),
            new PlanStep("step_2", "Execute the main action", ""),
            new PlanStep("step_3", "Synthesize the result", "")
        ));
    }

    private Plan replan(AgentContext context, Message input, Plan oldPlan, List<PlanStepResult> results) {
        return createPlan(context, input, List.of());
    }

    private boolean shouldReplan(List<PlanStepResult> results, int replanCount) {
        if (replanCount >= config.maxReplans()) return false;
        long failures = results.stream().filter(r -> !r.success()).count();
        return failures > 0 && (double) failures / Math.max(results.size(), 1) > config.replanThreshold();
    }

    private String synthesizeResults(AgentContext context, Message input, Plan plan, List<PlanStepResult> results) {
        StringBuilder sb = new StringBuilder();
        sb.append("Task: ").append(input.getContent()).append("\n\nResults:\n");
        for (PlanStepResult r : results) {
            sb.append("- ").append(r.output()).append("\n");
        }
        return sb.toString();
    }

    private String resolveModel(AgentContext context) {
        return context.getModel() != null && !context.getModel().isEmpty() ?
            context.getModel() : "qwen-turbo";
    }

    record Plan(String summary, List<PlanStep> steps) {}
    record PlanStep(String id, String description, String expectedOutput) {}
    record PlanStepResult(String stepId, boolean success, String output,
                           List<ToolResult> toolResults, TokenUsage tokenUsage) {}
}
