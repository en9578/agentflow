package com.agentflow.memory;

import com.agentflow.core.context.AgentContext;
import com.agentflow.core.message.AgentResponse;
import com.agentflow.core.message.Message;

import java.time.Instant;
import java.util.List;

public interface Memory {

    void save(AgentContext context, Message input, AgentResponse output);

    void saveInput(AgentContext context, Message input);

    void saveOutput(AgentContext context, AgentResponse output);

    List<Message> getHistory(AgentContext context);

    List<Message> getRecentHistory(AgentContext context, int count);

    List<Message> getHistoryByTimeRange(AgentContext context, Instant from, Instant to);

    List<Message> searchHistory(AgentContext context, String keyword);

    long getEstimatedTokenCount(AgentContext context);

    void clear(AgentContext context);

    void compress(AgentContext context);
}
