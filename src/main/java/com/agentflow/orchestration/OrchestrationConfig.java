package com.agentflow.orchestration;

import com.agentflow.core.annotation.OrchestrationMode;

import java.util.List;
import java.util.Map;

public class OrchestrationConfig {

    private OrchestrationMode mode;
    private List<String> agents;
    private List<String> workers;
    private String reducer;
    private String router;
    private Map<String, String> routeTable;
    private String supervisor;
    private int maxIterations = 10;
    private List<String> participants;
    private int maxRounds = 0;
    private long agentTimeoutMs = 0;
    private String model;
    private Map<String, Object> parameters;

    public OrchestrationMode getMode() { return mode; }
    public void setMode(OrchestrationMode mode) { this.mode = mode; }
    public List<String> getAgents() { return agents; }
    public void setAgents(List<String> agents) { this.agents = agents; }
    public List<String> getWorkers() { return workers; }
    public void setWorkers(List<String> workers) { this.workers = workers; }
    public String getReducer() { return reducer; }
    public void setReducer(String reducer) { this.reducer = reducer; }
    public String getRouter() { return router; }
    public void setRouter(String router) { this.router = router; }
    public Map<String, String> getRouteTable() { return routeTable; }
    public void setRouteTable(Map<String, String> routeTable) { this.routeTable = routeTable; }
    public String getSupervisor() { return supervisor; }
    public void setSupervisor(String supervisor) { this.supervisor = supervisor; }
    public int getMaxIterations() { return maxIterations; }
    public void setMaxIterations(int maxIterations) { this.maxIterations = maxIterations; }
    public List<String> getParticipants() { return participants; }
    public void setParticipants(List<String> participants) { this.participants = participants; }
    public int getMaxRounds() { return maxRounds; }
    public void setMaxRounds(int maxRounds) { this.maxRounds = maxRounds; }
    public long getAgentTimeoutMs() { return agentTimeoutMs; }
    public void setAgentTimeoutMs(long agentTimeoutMs) { this.agentTimeoutMs = agentTimeoutMs; }
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }
    public Map<String, Object> getParameters() { return parameters; }
    public void setParameters(Map<String, Object> parameters) { this.parameters = parameters; }

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private final OrchestrationConfig config = new OrchestrationConfig();

        public Builder mode(OrchestrationMode mode) { config.setMode(mode); return this; }
        public Builder agents(List<String> agents) { config.setAgents(agents); return this; }
        public Builder workers(List<String> workers) { config.setWorkers(workers); return this; }
        public Builder reducer(String reducer) { config.setReducer(reducer); return this; }
        public Builder router(String router) { config.setRouter(router); return this; }
        public Builder routeTable(Map<String, String> routeTable) { config.setRouteTable(routeTable); return this; }
        public Builder supervisor(String supervisor) { config.setSupervisor(supervisor); return this; }
        public Builder maxIterations(int max) { config.setMaxIterations(max); return this; }
        public Builder participants(List<String> participants) { config.setParticipants(participants); return this; }
        public Builder maxRounds(int max) { config.setMaxRounds(max); return this; }
        public Builder agentTimeoutMs(long timeout) { config.setAgentTimeoutMs(timeout); return this; }
        public OrchestrationConfig build() { return config; }
    }
}
