package com.agentflow.memory;

import com.agentflow.core.message.Message;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

public interface Blackboard {

    void post(Message message);

    void post(String key, Object value);

    void post(Message message, Set<String> tags);

    List<Message> read(String readerId);

    List<Message> readByTags(String readerId, Set<String> tags);

    List<Message> readSince(String readerId, Instant since);

    Optional<Object> get(String key);

    Optional<Object> take(String key);

    Subscription subscribe(String subscriberId, Predicate<Message> filter, Consumer<Message> handler);

    void unsubscribe(Subscription subscription);

    void clear();

    BlackboardSnapshot snapshot();

    record BlackboardSnapshot(List<Message> messages, java.util.Map<String, Object> keyValues,
                               java.time.Instant capturedAt) {}
    record BlackboardStats(int totalMessages, int totalKeys, int activeSubscriptions,
                            long estimatedSizeBytes) {}
}
