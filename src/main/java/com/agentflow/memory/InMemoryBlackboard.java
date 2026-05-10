package com.agentflow.memory;

import com.agentflow.core.message.Message;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;

public class InMemoryBlackboard implements Blackboard {

    private static final Logger log = LoggerFactory.getLogger(InMemoryBlackboard.class);

    private final List<Message> messages = Collections.synchronizedList(new ArrayList<>());
    private final ConcurrentHashMap<String, Object> keyValues = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Set<Integer>> tagIndex = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, SubscriptionEntry> subscriptions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Integer> readPositions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Instant> expiryMap = new ConcurrentHashMap<>();

    @Override
    public void post(Message message) {
        post(message, Set.of());
    }

    @Override
    public void post(String key, Object value) {
        keyValues.put(key, value);
    }

    @Override
    public void post(Message message, Set<String> tags) {
        int index;
        synchronized (messages) {
            messages.add(message);
            index = messages.size() - 1;
        }
        for (String tag : tags) {
            tagIndex.computeIfAbsent(tag, k -> ConcurrentHashMap.newKeySet()).add(index);
        }
        notifySubscribers(message, tags);
    }

    @Override
    public List<Message> read(String readerId) {
        synchronized (messages) {
            int lastRead = readPositions.getOrDefault(readerId, -1);
            if (lastRead >= messages.size() - 1) return List.of();
            int start = lastRead + 1;
            List<Message> newMessages = new ArrayList<>(messages.subList(start, messages.size()));
            readPositions.put(readerId, messages.size() - 1);
            cleanupExpired();
            return newMessages;
        }
    }

    @Override
    public List<Message> readByTags(String readerId, Set<String> tags) {
        Set<Integer> indices = new HashSet<>();
        for (String tag : tags) {
            indices.addAll(tagIndex.getOrDefault(tag, Set.of()));
        }
        return indices.stream()
            .filter(i -> i >= 0 && i < messages.size())
            .map(messages::get)
            .filter(Objects::nonNull)
            .collect(Collectors.toList());
    }

    @Override
    public List<Message> readSince(String readerId, Instant since) {
        synchronized (messages) {
            return messages.stream()
                .filter(m -> m.getTimestamp() != null && m.getTimestamp().isAfter(since))
                .collect(Collectors.toList());
        }
    }

    @Override
    public Optional<Object> get(String key) {
        return Optional.ofNullable(keyValues.get(key));
    }

    @Override
    public Optional<Object> take(String key) {
        return Optional.ofNullable(keyValues.remove(key));
    }

    @Override
    public Subscription subscribe(String subscriberId, Predicate<Message> filter, Consumer<Message> handler) {
        String subId = UUID.randomUUID().toString();
        subscriptions.put(subId, new SubscriptionEntry(subscriberId, filter, handler));
        return new Subscription(subId, this);
    }

    @Override
    public void unsubscribe(Subscription subscription) {
        subscriptions.remove(subscription.id());
    }

    @Override
    public void clear() {
        messages.clear();
        keyValues.clear();
        tagIndex.clear();
        readPositions.clear();
        expiryMap.clear();
    }

    @Override
    public BlackboardSnapshot snapshot() {
        return new BlackboardSnapshot(
            new ArrayList<>(messages), new HashMap<>(keyValues), Instant.now()
        );
    }

    private void notifySubscribers(Message message, Set<String> tags) {
        for (SubscriptionEntry entry : subscriptions.values()) {
            if (entry.filter.test(message)) {
                try {
                    entry.handler.accept(message);
                } catch (Exception e) {
                    log.error("Error notifying subscriber {}: {}", entry.subscriberId, e.getMessage());
                }
            }
        }
    }

    private void cleanupExpired() {
        Instant now = Instant.now();
        expiryMap.forEach((key, expiry) -> {
            if (now.isAfter(expiry)) {
                keyValues.remove(key);
                expiryMap.remove(key);
            }
        });
    }

    private record SubscriptionEntry(String subscriberId, Predicate<Message> filter,
                                      Consumer<Message> handler) {}
}
