package com.agentflow.reasoning;

import com.agentflow.core.ToolDefinition;
import com.agentflow.core.annotation.ReasoningMode;
import com.agentflow.core.context.AgentContext;
import com.agentflow.core.message.Message;

import java.util.List;

public interface ReasoningLoop {

    ReasoningResult execute(AgentContext context, Message input, List<ToolDefinition> availableTools);

    ReasoningMode getMode();
}
