package com.agentflow.core.registry;

import com.agentflow.core.Agent;
import com.agentflow.core.AgentMetadata;
import com.agentflow.core.annotation.AgentRole;
import com.agentflow.core.annotation.ReasoningMode;
import com.agentflow.core.exception.AgentDefinitionException;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class InMemoryAgentRegistry implements AgentRegistry {

    private final ConcurrentHashMap<String, Agent> agents = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AgentMetadata> metadataMap = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Set<String>> tagIndex = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<AgentRole, Set<String>> roleIndex = new ConcurrentHashMap<>();

    @Override
    public void register(Agent agent) {
        String name = agent.getMetadata().name();
        if (agents.containsKey(name)) {
            throw new AgentDefinitionException("Duplicate agent name: " + name);
        }
        agents.put(name, agent);
        metadataMap.put(name, agent.getMetadata());
        for (String tag : agent.getMetadata().tags()) {
            tagIndex.computeIfAbsent(tag, k -> ConcurrentHashMap.newKeySet()).add(name);
        }
        roleIndex.computeIfAbsent(agent.getMetadata().role(),
            k -> ConcurrentHashMap.newKeySet()).add(name);
    }

    @Override
    public void unregister(String agentName) {
        Agent removed = agents.remove(agentName);
        metadataMap.remove(agentName);
        if (removed != null) {
            for (String tag : removed.getMetadata().tags()) {
                Set<String> names = tagIndex.get(tag);
                if (names != null) names.remove(agentName);
            }
            Set<String> names = roleIndex.get(removed.getMetadata().role());
            if (names != null) names.remove(agentName);
        }
    }

    @Override
    public Optional<Agent> get(String name) {
        return Optional.ofNullable(agents.get(name));
    }

    @Override
    public List<Agent> findByTags(String... tags) {
        if (tags.length == 0) return List.of();
        Set<String> result = new HashSet<>(tagIndex.getOrDefault(tags[0], Set.of()));
        for (int i = 1; i < tags.length; i++) {
            result.retainAll(tagIndex.getOrDefault(tags[i], Set.of()));
        }
        return result.stream().map(agents::get).filter(Objects::nonNull).toList();
    }

    @Override
    public List<Agent> findByRole(AgentRole role) {
        return roleIndex.getOrDefault(role, Set.of()).stream()
            .map(agents::get).filter(Objects::nonNull).toList();
    }

    @Override
    public List<Agent> findByReasoningMode(ReasoningMode mode) {
        return agents.values().stream()
            .filter(a -> a.getMetadata().reasoningMode() == mode).toList();
    }

    @Override
    public Collection<Agent> findAll() {
        return new ArrayList<>(agents.values());
    }

    @Override
    public Optional<AgentMetadata> getMetadata(String name) {
        return Optional.ofNullable(metadataMap.get(name));
    }

    @Override
    public List<AgentMetadata> getAllMetadata() {
        return new ArrayList<>(metadataMap.values());
    }

    @Override
    public boolean contains(String name) {
        return agents.containsKey(name);
    }

    @Override
    public int size() {
        return agents.size();
    }
}
