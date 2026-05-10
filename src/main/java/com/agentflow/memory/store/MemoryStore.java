package com.agentflow.memory.store;

import com.agentflow.core.message.Message;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

public interface MemoryStore {

    void append(String sessionId, String agentId, Message message);

    List<Message> getMessages(String sessionId, String agentId);

    List<Message> getMessages(String sessionId, String agentId, int offset, int limit);

    long count(String sessionId, String agentId);

    void deleteMessages(String sessionId, String agentId);

    void saveSummary(String sessionId, String agentId, Message summary);

    Optional<Message> getSummary(String sessionId, String agentId);

    void clear(String sessionId);

    void expireSessions(Duration ttl);

    MemoryStoreType getType();
}
