package com.agentflow.reasoning.direct;

import com.agentflow.core.ToolDefinition;
import com.agentflow.core.annotation.ReasoningMode;
import com.agentflow.core.context.AgentContext;
import com.agentflow.core.message.Message;
import com.agentflow.core.message.TokenUsage;
import com.agentflow.model.ModelRequest;
import com.agentflow.model.ModelResponse;
import com.agentflow.model.ModelRouter;
import com.agentflow.reasoning.ReasoningLoop;
import com.agentflow.reasoning.ReasoningResult;
import com.agentflow.reasoning.ReasoningStep;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class DirectCallReasoningLoop implements ReasoningLoop {

    private final ModelRouter modelRouter;

    public DirectCallReasoningLoop(ModelRouter modelRouter) {
        this.modelRouter = modelRouter;
    }

    @Override
    public ReasoningMode getMode() { return ReasoningMode.DIRECT; }

    @Override
    public ReasoningResult execute(AgentContext context, Message input, List<ToolDefinition> availableTools) {
        long startTime = System.currentTimeMillis();

        List<Message> messages = new ArrayList<>();
        messages.add(Message.system("You are a helpful assistant. Answer the user's question directly."));
        messages.add(input);

        ModelRequest request = ModelRequest.builder()
            .model(resolveModel(context))
            .messages(messages)
            .tools(availableTools)
            .build();

        ModelResponse response = modelRouter.route(request);

        List<ReasoningStep> steps = List.of(
            ReasoningStep.finalAnswer(response.getContent(), response.getTokenUsage())
        );

        return ReasoningResult.success(steps, response.getContent(),
            response.getTokenUsage(), 1, System.currentTimeMillis() - startTime);
    }

    private String resolveModel(AgentContext context) {
        if (context.getModel() != null && !context.getModel().isEmpty()) {
            return context.getModel();
        }
        return modelRouter.getDefaultModel();
    }
}
