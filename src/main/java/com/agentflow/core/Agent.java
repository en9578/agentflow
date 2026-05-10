package com.agentflow.core;

import com.agentflow.core.context.AgentContext;
import com.agentflow.core.message.AgentResponse;
import com.agentflow.core.message.Message;

import java.util.List;
import java.util.concurrent.CompletableFuture;

public interface Agent {

    AgentMetadata getMetadata();

    AgentResponse receive(AgentContext context, Message message);

    default CompletableFuture<AgentResponse> receiveAsync(AgentContext context, Message message) {
        return CompletableFuture.supplyAsync(() -> receive(context, message));
    }

    List<ToolDefinition> getTools();

    default void onInit(AgentContext context) {}

    default void onDestroy(AgentContext context) {}

    default boolean canHandle(Message message) { return true; }
}
