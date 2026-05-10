package com.agentflow.memory;

import com.agentflow.core.context.AgentContext;
import com.agentflow.core.message.AgentResponse;
import com.agentflow.core.message.Message;
import com.agentflow.memory.store.MemoryStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

public class ConversationMemory implements Memory {

    private static final Logger log = LoggerFactory.getLogger(ConversationMemory.class);

    private final MemoryStore store;
    private final ConversationMemoryConfig config;

    public record ConversationMemoryConfig(
        int maxMessages, long maxTokenBudget, int windowSize,
        boolean autoCompress, int compressThreshold, int summaryMaxTokens,
        String systemPrompt, double importanceThreshold
    ) {
        public static ConversationMemoryConfig defaults() {
            return new ConversationMemoryConfig(100, 128_000, 20, true, 50, 2048, "", 0.8);
        }
    }

    public ConversationMemory(MemoryStore store, ConversationMemoryConfig config) {
        this.store = store;
        this.config = config;
    }

    @Override
    public void save(AgentContext context, Message input, AgentResponse output) {
        String sessionId = context.getSessionId();
        String agentId = context.getAgentId();
        if (input != null) {
            store.append(sessionId, agentId, input.withMetadata("agent_id", agentId));
        }
        if (output != null && output.getContent() != null) {
            Message outputMsg = Message.assistant(output.getContent(), input != null ? input.getId() : null);
            store.append(sessionId, agentId, outputMsg);
        }
        long messageCount = store.count(sessionId, agentId);
        if (config.autoCompress() && messageCount >= config.compressThreshold()) {
            log.info("Auto-compressing memory for {}/{}: {} messages", sessionId, agentId, messageCount);
            compress(context);
        }
    }

    @Override
    public void saveInput(AgentContext context, Message input) {
        if (input != null) {
            store.append(context.getSessionId(), context.getAgentId(),
                input.withMetadata("agent_id", context.getAgentId()));
        }
    }

    @Override
    public void saveOutput(AgentContext context, AgentResponse output) {
        if (output != null && output.getContent() != null) {
            store.append(context.getSessionId(), context.getAgentId(),
                Message.assistant(output.getContent(), null));
        }
    }

    @Override
    public List<Message> getHistory(AgentContext context) {
        return store.getMessages(context.getSessionId(), context.getAgentId());
    }

    @Override
    public List<Message> getRecentHistory(AgentContext context, int count) {
        List<Message> allMessages = store.getMessages(context.getSessionId(), context.getAgentId());
        int windowCount = Math.min(config.windowSize(), count);
        if (allMessages.size() <= windowCount) return allMessages;

        List<Message> result = new ArrayList<>();
        if (!config.systemPrompt().isEmpty()) {
            result.add(Message.system(config.systemPrompt()));
        }
        Optional<Message> summary = store.getSummary(context.getSessionId(), context.getAgentId());
        summary.ifPresent(result::add);
        result.addAll(allMessages.subList(allMessages.size() - windowCount, allMessages.size()));
        return result;
    }

    @Override
    public List<Message> getHistoryByTimeRange(AgentContext context, Instant from, Instant to) {
        return store.getMessages(context.getSessionId(), context.getAgentId()).stream()
            .filter(m -> m.getTimestamp() != null &&
                         !m.getTimestamp().isBefore(from) && !m.getTimestamp().isAfter(to))
            .collect(Collectors.toList());
    }

    @Override
    public List<Message> searchHistory(AgentContext context, String keyword) {
        String lower = keyword.toLowerCase();
        return store.getMessages(context.getSessionId(), context.getAgentId()).stream()
            .filter(m -> m.getContent() != null && m.getContent().toLowerCase().contains(lower))
            .collect(Collectors.toList());
    }

    @Override
    public long getEstimatedTokenCount(AgentContext context) {
        return store.getMessages(context.getSessionId(), context.getAgentId()).stream()
            .mapToLong(m -> estimateTokens(m.getContent()))
            .sum();
    }

    @Override
    public void clear(AgentContext context) {
        store.deleteMessages(context.getSessionId(), context.getAgentId());
    }

    @Override
    public void compress(AgentContext context) {
        List<Message> messages = store.getMessages(context.getSessionId(), context.getAgentId());
        if (messages.size() <= config.windowSize()) return;

        List<Message> toKeep = messages.subList(messages.size() - config.windowSize(), messages.size());
        List<Message> toCompress = messages.subList(0, messages.size() - config.windowSize());

        String summaryContent = "## Conversation Summary\n" + toCompress.stream()
            .map(m -> "[" + m.getRole() + "]: " + m.getContent())
            .collect(Collectors.joining("\n"));

        store.saveSummary(context.getSessionId(), context.getAgentId(),
            Message.system(summaryContent));
        store.deleteMessages(context.getSessionId(), context.getAgentId());
        for (Message msg : toKeep) {
            store.append(context.getSessionId(), context.getAgentId(), msg);
        }
    }

    private long estimateTokens(String text) {
        if (text == null || text.isEmpty()) return 0;
        int chineseChars = 0;
        for (char c : text.toCharArray()) {
            if (Character.UnicodeBlock.of(c) == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS) {
                chineseChars++;
            }
        }
        int otherChars = text.length() - chineseChars;
        return (long) Math.ceil(chineseChars / 1.5 + otherChars / 4.0);
    }
}
