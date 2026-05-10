package com.agentflow.memory.store;

import com.agentflow.core.message.Message;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class InMemoryMemoryStore implements MemoryStore {

    private static final Logger log = LoggerFactory.getLogger(InMemoryMemoryStore.class);

    private final ConcurrentHashMap<String, ConcurrentHashMap<String, List<Message>>> store = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ConcurrentHashMap<String, Message>> summaries = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Instant> lastAccessTimes = new ConcurrentHashMap<>();

    @Override
    public void append(String sessionId, String agentId, Message message) {
        store.computeIfAbsent(sessionId, k -> new ConcurrentHashMap<>())
             .computeIfAbsent(agentId, k -> Collections.synchronizedList(new ArrayList<>()))
             .add(message);
        lastAccessTimes.put(sessionId, Instant.now());
    }

    @Override
    public List<Message> getMessages(String sessionId, String agentId) {
        var agentMessages = store.getOrDefault(sessionId, new ConcurrentHashMap<>()).get(agentId);
        return agentMessages != null ? new ArrayList<>(agentMessages) : List.of();
    }

    @Override
    public List<Message> getMessages(String sessionId, String agentId, int offset, int limit) {
        List<Message> all = getMessages(sessionId, agentId);
        if (offset >= all.size()) return List.of();
        int end = Math.min(offset + limit, all.size());
        return all.subList(offset, end);
    }

    @Override
    public long count(String sessionId, String agentId) {
        return getMessages(sessionId, agentId).size();
    }

    @Override
    public void deleteMessages(String sessionId, String agentId) {
        var sessionStore = store.get(sessionId);
        if (sessionStore != null) sessionStore.remove(agentId);
    }

    @Override
    public void saveSummary(String sessionId, String agentId, Message summary) {
        summaries.computeIfAbsent(sessionId, k -> new ConcurrentHashMap<>())
                 .put(agentId, summary);
    }

    @Override
    public Optional<Message> getSummary(String sessionId, String agentId) {
        var sessionSummaries = summaries.get(sessionId);
        return sessionSummaries != null ? Optional.ofNullable(sessionSummaries.get(agentId)) : Optional.empty();
    }

    @Override
    public void clear(String sessionId) {
        store.remove(sessionId);
        summaries.remove(sessionId);
        lastAccessTimes.remove(sessionId);
    }

    @Override
    public void expireSessions(Duration ttl) {
        Instant cutoff = Instant.now().minus(ttl);
        lastAccessTimes.forEach((sessionId, lastAccess) -> {
            if (lastAccess.isBefore(cutoff)) {
                clear(sessionId);
                log.info("Expired memory session: {}", sessionId);
            }
        });
    }

    @Override
    public MemoryStoreType getType() { return MemoryStoreType.IN_MEMORY; }
}
