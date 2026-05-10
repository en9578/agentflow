package com.agentflow.core.registry;

import com.agentflow.core.Agent;
import com.agentflow.core.AgentMetadata;
import com.agentflow.core.annotation.AgentRole;
import com.agentflow.core.annotation.ReasoningMode;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AgentRegistry {

    void register(Agent agent);

    void unregister(String agentName);

    Optional<Agent> get(String name);

    List<Agent> findByTags(String... tags);

    List<Agent> findByRole(AgentRole role);

    List<Agent> findByReasoningMode(ReasoningMode mode);

    Collection<Agent> findAll();

    Optional<AgentMetadata> getMetadata(String name);

    List<AgentMetadata> getAllMetadata();

    boolean contains(String name);

    int size();
}
