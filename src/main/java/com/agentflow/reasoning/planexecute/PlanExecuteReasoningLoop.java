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
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

public class PlanExecuteReasoningLoop implements ReasoningLoop {

    private static final Logger log = LoggerFactory.getLogger(PlanExecuteReasoningLoop.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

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

        String model = resolveModel(context);
        List<Message> conversation = new ArrayList<>();
        conversation.add(input);

        Plan plan = generatePlan(model, input.getContent(), availableTools, steps);

        List<CompletedStep> completedSteps = new ArrayList<>();
        int replanCount = 0;
        boolean planChanged = true;

        while (planChanged && replanCount <= config.maxReplans()) {
            planChanged = false;

            for (int stepIdx = 0; stepIdx < plan.steps().size(); stepIdx++) {
                PlanStep step = plan.steps().get(stepIdx);

                log.info("Executing step {}/{}: {}", stepIdx + 1, plan.steps().size(), step.description());

                StepResult result = executeStep(context, model, input.getContent(), plan, step,
                    completedSteps, availableTools, conversation);

                if (result.tokenUsage() != null) {
                    totalUsage = totalUsage.merge(result.tokenUsage());
                }

                steps.add(ReasoningStep.thought(
                    "Step " + (stepIdx + 1) + " [" + (result.success() ? "OK" : "FAIL") + "]: " + step.description()));

                if (result.success()) {
                    completedSteps.add(new CompletedStep(step, result));
                } else {
                    completedSteps.add(new CompletedStep(step, result));

                    if (replanCount < config.maxReplans()) {
                        log.warn("Step '{}' failed, triggering replan #{}. Error: {}",
                            step.description(), replanCount + 1, result.errorMessage());
                        replanCount++;

                        Plan newPlan = replan(model, input.getContent(), plan,
                            completedSteps, availableTools, result.errorMessage());

                        if (!newPlan.steps().isEmpty() && !plansEqual(plan, newPlan)) {
                            plan = newPlan;
                            completedSteps.clear();
                            planChanged = true;
                            steps.add(ReasoningStep.thought(
                                "Replan #" + replanCount + ": " + newPlan.summary()));
                        } else {
                            plan = newPlan;
                        }
                        break;
                    }
                }
            }
        }

        String finalAnswer = synthesize(model, input.getContent(), completedSteps, steps);
        steps.add(ReasoningStep.finalAnswer(finalAnswer, totalUsage));

        return ReasoningResult.success(steps, finalAnswer, totalUsage,
            completedSteps.size(), System.currentTimeMillis() - startTime);
    }

    private Plan generatePlan(String model, String task, List<ToolDefinition> tools,
                               List<ReasoningStep> steps) {
        StringBuilder toolList = new StringBuilder();
        if (tools != null && !tools.isEmpty()) {
            for (ToolDefinition t : tools) {
                toolList.append("- ").append(t.getName()).append(": ").append(t.getDescription()).append("\n");
            }
        }

        String prompt = String.format("""
            You are a task planner. Given a task and available tools, create a step-by-step execution plan.

            TASK: %s

            AVAILABLE TOOLS:
            %s

            IMPORTANT: If the task requires tool calls, plan steps that explicitly use these tools.
            Each step should be a concrete action, not abstract.

            Respond ONLY with a JSON object:
            {
              "summary": "brief plan description",
              "steps": [
                {"id": "step_1", "description": "concrete action to take, including tool name if applicable"},
                {"id": "step_2", "description": "next concrete action"}
              ]
            }
            """, task, toolList.isEmpty() ? "(no tools available - use reasoning only)" : toolList.toString());

        ModelResponse response = modelRouter.route(ModelRequest.builder()
            .model(model)
            .messages(List.of(Message.user(prompt)))
            .build());

        if (response.getTokenUsage() != null) {
            steps.add(ReasoningStep.thought("Planning token usage: " + response.getTokenUsage().getTotalTokens()));
        }

        try {
            String json = extractJson(response.getContent());
            JsonNode root = MAPPER.readTree(json);
            String summary = root.has("summary") ? root.get("summary").asText() : "Generated plan";

            List<PlanStep> planSteps = new ArrayList<>();
            if (root.has("steps") && root.get("steps").isArray()) {
                for (JsonNode stepNode : root.get("steps")) {
                    String id = stepNode.has("id") ? stepNode.get("id").asText() : "step_" + (planSteps.size() + 1);
                    String desc = stepNode.has("description") ? stepNode.get("description").asText() : "";
                    planSteps.add(new PlanStep(id, desc));
                }
            }

            if (planSteps.isEmpty()) {
                planSteps.add(new PlanStep("step_1", "Execute the task: " + task));
            }

            steps.add(ReasoningStep.thought("Plan: " + summary + " (" + planSteps.size() + " steps)"));
            return new Plan(summary, planSteps);
        } catch (Exception e) {
            log.warn("Failed to parse plan JSON, using fallback plan: {}", e.getMessage());
            steps.add(ReasoningStep.thought("Plan: (fallback)"));
            return new Plan(task, List.of(new PlanStep("step_1", task)));
        }
    }

    private StepResult executeStep(AgentContext context, String model, String task, Plan plan, PlanStep step,
                                    List<CompletedStep> previousResults, List<ToolDefinition> tools,
                                    List<Message> conversation) {
        StringBuilder contextBuilder = new StringBuilder();
        contextBuilder.append("TASK: ").append(task).append("\n\n");
        contextBuilder.append("PLAN: ").append(plan.summary()).append("\n");
        contextBuilder.append("Steps in plan: ").append(plan.steps().size()).append("\n\n");

        if (!previousResults.isEmpty()) {
            contextBuilder.append("PREVIOUS STEP RESULTS:\n");
            for (int i = 0; i < previousResults.size(); i++) {
                CompletedStep prev = previousResults.get(i);
                contextBuilder.append("  Step ").append(i + 1).append(" [")
                    .append(prev.result.success() ? "SUCCESS" : "FAILED").append("]: ")
                    .append(prev.step.description()).append("\n");
                contextBuilder.append("    Output: ").append(prev.result.output()).append("\n");
                if (!prev.result.success()) {
                    contextBuilder.append("    Error: ").append(prev.result.errorMessage()).append("\n");
                }
            }
            contextBuilder.append("\n");
        }

        contextBuilder.append("CURRENT STEP (").append(step.id()).append("): ")
            .append(step.description()).append("\n\n");
        contextBuilder.append("Execute this step and return your result. ");
        contextBuilder.append("If you need to call tools, use the available tool calling mechanism.\n");

        ModelResponse response = modelRouter.route(ModelRequest.builder()
            .model(model)
            .messages(List.of(Message.user(contextBuilder.toString())))
            .tools(tools)
            .build());

        TokenUsage usage = response.getTokenUsage();

        List<ToolResult> toolResults = new ArrayList<>();
        if (response.getToolCalls() != null && !response.getToolCalls().isEmpty()) {
            log.info("Step '{}' returned {} tool call(s)", step.description(), response.getToolCalls().size());
            for (ToolCall toolCall : response.getToolCalls()) {
                try {
                    String result = toolExecutor.execute(toolCall, tools, context);
                    toolResults.add(ToolResult.success(toolCall.id(), result, 0));
                    log.info("  Tool {} → {}", toolCall.functionName(),
                        result.length() > 100 ? result.substring(0, 100) + "..." : result);
                } catch (Exception e) {
                    log.error("  Tool {} failed: {}", toolCall.functionName(), e.getMessage());
                    toolResults.add(ToolResult.failure(toolCall.id(), e.getMessage(), 0));
                }
            }

            if (!toolResults.isEmpty()) {
                StringBuilder followUp = new StringBuilder(contextBuilder.toString());
                followUp.append("\n--- Tool Results ---\n");
                for (ToolResult tr : toolResults) {
                    followUp.append("Tool returned: ").append(tr.output()).append("\n");
                }
                followUp.append("\nBased on these tool results, provide your step output.\n");

                ModelResponse finalResponse = modelRouter.route(ModelRequest.builder()
                    .model(model)
                    .messages(List.of(Message.user(followUp.toString())))
                    .build());

                if (finalResponse.getTokenUsage() != null && usage != null) {
                    usage = usage.merge(finalResponse.getTokenUsage());
                }

                return new StepResult(true, finalResponse.getContent(), toolResults,
                    null, usage);
            }
        }

        boolean success = response.getToolCalls() == null || response.getToolCalls().isEmpty()
            || !toolResults.isEmpty();
        return new StepResult(success, response.getContent(), toolResults, null, usage);
    }

    private Plan replan(String model, String task, Plan oldPlan,
                         List<CompletedStep> results, List<ToolDefinition> tools,
                         String lastError) {
        StringBuilder resultsSummary = new StringBuilder();
        for (int i = 0; i < results.size(); i++) {
            CompletedStep prev = results.get(i);
            resultsSummary.append("  Step ").append(i + 1).append(" [")
                .append(prev.result.success() ? "SUCCESS" : "FAILED").append("]: ")
                .append(prev.step.description()).append("\n");
            resultsSummary.append("    Output: ").append(prev.result.output()).append("\n");
            if (!prev.result.success()) {
                resultsSummary.append("    Error: ").append(prev.result.errorMessage()).append("\n");
            }
        }

        StringBuilder toolList = new StringBuilder();
        if (tools != null && !tools.isEmpty()) {
            for (ToolDefinition t : tools) {
                toolList.append("- ").append(t.getName()).append(": ").append(t.getDescription()).append("\n");
            }
        }

        String prompt = String.format("""
            REVISE THE PLAN based on execution results.

            ORIGINAL TASK: %s

            ORIGINAL PLAN:
              Summary: %s
              Steps: %d total

            EXECUTION RESULTS SO FAR:
            %s

            LAST ERROR: %s

            AVAILABLE TOOLS:
            %s

            Create a REVISED plan that:
            1. Keeps successful steps
            2. Replaces failed steps with alternative approaches
            3. May add new steps to handle issues

            Respond ONLY with JSON: {"summary": "revised plan", "steps": [{"id": "...", "description": "..."}]}
            """, task, oldPlan.summary(), oldPlan.steps().size(),
            resultsSummary.toString(), lastError,
            toolList.isEmpty() ? "(none)" : toolList.toString());

        ModelResponse response = modelRouter.route(ModelRequest.builder()
            .model(model)
            .messages(List.of(Message.user(prompt)))
            .build());

        try {
            String json = extractJson(response.getContent());
            JsonNode root = MAPPER.readTree(json);
            String summary = root.has("summary") ? root.get("summary").asText() : "Revised plan";

            List<PlanStep> newSteps = new ArrayList<>();
            if (root.has("steps") && root.get("steps").isArray()) {
                for (JsonNode stepNode : root.get("steps")) {
                    String id = stepNode.has("id") ? stepNode.get("id").asText() : "step_" + (newSteps.size() + 1);
                    String desc = stepNode.has("description") ? stepNode.get("description").asText() : "";
                    newSteps.add(new PlanStep(id, desc));
                }
            }

            if (newSteps.isEmpty()) {
                newSteps = oldPlan.steps();
            }

            return new Plan(summary, newSteps);
        } catch (Exception e) {
            log.warn("Failed to parse replan JSON, reusing old plan");
            return oldPlan;
        }
    }

    private String synthesize(String model, String task, List<CompletedStep> results,
                               List<ReasoningStep> steps) {
        StringBuilder resultsText = new StringBuilder();
        for (int i = 0; i < results.size(); i++) {
            CompletedStep r = results.get(i);
            resultsText.append("Step ").append(i + 1).append(" (")
                .append(r.result.success() ? "SUCCESS" : "FAILED").append("): ")
                .append(r.step.description()).append("\n");
            resultsText.append("  Output: ").append(r.result.output()).append("\n\n");
        }

        String prompt = String.format("""
            Synthesize the following step-by-step execution results into a coherent final answer.

            ORIGINAL TASK: %s

            EXECUTION RESULTS:
            %s

            Provide a clear, comprehensive final answer that incorporates all step outputs.
            """, task, resultsText.toString());

        ModelResponse response = modelRouter.route(ModelRequest.builder()
            .model(model)
            .messages(List.of(Message.user(prompt)))
            .build());

        return response.getContent();
    }

    private String extractJson(String content) {
        int start = content.indexOf('{');
        int end = content.lastIndexOf('}');
        if (start >= 0 && end > start) {
            return content.substring(start, end + 1);
        }
        return "{}";
    }

    private boolean plansEqual(Plan a, Plan b) {
        if (a.steps().size() != b.steps().size()) return false;
        for (int i = 0; i < a.steps().size(); i++) {
            if (!a.steps().get(i).description().equals(b.steps().get(i).description())) return false;
        }
        return true;
    }

    private String resolveModel(AgentContext context) {
        if (context.getModel() != null && !context.getModel().isEmpty()) {
            return context.getModel();
        }
        return modelRouter.getDefaultModel();
    }

    record Plan(String summary, List<PlanStep> steps) {}
    record PlanStep(String id, String description) {}
    record CompletedStep(PlanStep step, StepResult result) {}
    record StepResult(boolean success, String output, List<ToolResult> toolResults,
                       String errorMessage, TokenUsage tokenUsage) {}
}