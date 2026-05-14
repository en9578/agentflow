package com.agentflow.config;

import com.agentflow.core.annotation.OrchestrationMode;
import com.agentflow.core.annotation.ReasoningMode;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.*;

@ConfigurationProperties(prefix = "agentflow")
public class AgentFlowProperties {

    private boolean enabled = true;
    private String basePackage = "";
    private ModelConfig model = new ModelConfig();
    private MemoryConfig memory = new MemoryConfig();
    private ReasoningConfig reasoning = new ReasoningConfig();
    private ToolConfig tool = new ToolConfig();
    private OrchestrationConfig orchestration = new OrchestrationConfig();
    private Map<String, AgentConfig> agents = new HashMap<>();
    private List<McpServerConfig> mcpServers = new ArrayList<>();

    public static class ModelConfig {
        private String defaultModel = "qwen-turbo";
        private String defaultProvider = "spring-ai";
        private int defaultMaxTokens = 4096;
        private double defaultTemperature = 0.7;
        private int maxRetries = 3;
        private long retryDelayMs = 1000;
        private List<String> fallbackModels = new ArrayList<>();
        private Map<String, ProviderConfig> providers = new HashMap<>();

        public String getDefaultModel() { return defaultModel; }
        public void setDefaultModel(String v) { this.defaultModel = v; }
        public String getDefaultProvider() { return defaultProvider; }
        public void setDefaultProvider(String v) { this.defaultProvider = v; }
        public int getDefaultMaxTokens() { return defaultMaxTokens; }
        public void setDefaultMaxTokens(int v) { this.defaultMaxTokens = v; }
        public double getDefaultTemperature() { return defaultTemperature; }
        public void setDefaultTemperature(double v) { this.defaultTemperature = v; }
        public int getMaxRetries() { return maxRetries; }
        public void setMaxRetries(int v) { this.maxRetries = v; }
        public long getRetryDelayMs() { return retryDelayMs; }
        public void setRetryDelayMs(long v) { this.retryDelayMs = v; }
        public List<String> getFallbackModels() { return fallbackModels; }
        public void setFallbackModels(List<String> v) { this.fallbackModels = v; }
        public Map<String, ProviderConfig> getProviders() { return providers; }
        public void setProviders(Map<String, ProviderConfig> v) { this.providers = v; }
    }

    public static class ProviderConfig {
        private String type;
        private String apiKey;
        private String baseUrl;
        private List<String> models = new ArrayList<>();

        public String getType() { return type; }
        public void setType(String v) { this.type = v; }
        public String getApiKey() { return apiKey; }
        public void setApiKey(String v) { this.apiKey = v; }
        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String v) { this.baseUrl = v; }
        public List<String> getModels() { return models; }
        public void setModels(List<String> v) { this.models = v; }
    }

    public static class MemoryConfig {
        private String store = "in-memory";
        private int maxMessages = 100;
        private long maxTokenBudget = 128_000;
        private int windowSize = 20;
        private boolean autoCompress = true;
        private int compressThreshold = 50;
        private String redisPrefix = "agentflow:memory:";
        private long sessionTtlMinutes = 60;

        public String getStore() { return store; }
        public void setStore(String v) { this.store = v; }
        public int getMaxMessages() { return maxMessages; }
        public void setMaxMessages(int v) { this.maxMessages = v; }
        public long getMaxTokenBudget() { return maxTokenBudget; }
        public void setMaxTokenBudget(long v) { this.maxTokenBudget = v; }
        public int getWindowSize() { return windowSize; }
        public void setWindowSize(int v) { this.windowSize = v; }
        public boolean isAutoCompress() { return autoCompress; }
        public void setAutoCompress(boolean v) { this.autoCompress = v; }
        public int getCompressThreshold() { return compressThreshold; }
        public void setCompressThreshold(int v) { this.compressThreshold = v; }
        public String getRedisPrefix() { return redisPrefix; }
        public void setRedisPrefix(String v) { this.redisPrefix = v; }
        public long getSessionTtlMinutes() { return sessionTtlMinutes; }
        public void setSessionTtlMinutes(long v) { this.sessionTtlMinutes = v; }
    }

    public static class ReasoningConfig {
        private ReasoningMode defaultMode = ReasoningMode.REACT;
        private int reactMaxIterations = 15;
        private int planExecuteMaxSteps = 20;
        private int planExecuteMaxReplans = 3;

        public ReasoningMode getDefaultMode() { return defaultMode; }
        public void setDefaultMode(ReasoningMode v) { this.defaultMode = v; }
        public int getReactMaxIterations() { return reactMaxIterations; }
        public void setReactMaxIterations(int v) { this.reactMaxIterations = v; }
        public int getPlanExecuteMaxSteps() { return planExecuteMaxSteps; }
        public void setPlanExecuteMaxSteps(int v) { this.planExecuteMaxSteps = v; }
        public int getPlanExecuteMaxReplans() { return planExecuteMaxReplans; }
        public void setPlanExecuteMaxReplans(int v) { this.planExecuteMaxReplans = v; }
    }

    public static class ToolConfig {
        private boolean securityEnabled = false;
        private boolean defaultAllow = true;
        private long defaultTimeoutMs = 30_000;
        private int maxConcurrentExecutions = 10;
        private boolean mcpEnabled = false;

        public boolean isSecurityEnabled() { return securityEnabled; }
        public void setSecurityEnabled(boolean v) { this.securityEnabled = v; }
        public boolean isDefaultAllow() { return defaultAllow; }
        public void setDefaultAllow(boolean v) { this.defaultAllow = v; }
        public long getDefaultTimeoutMs() { return defaultTimeoutMs; }
        public void setDefaultTimeoutMs(long v) { this.defaultTimeoutMs = v; }
        public int getMaxConcurrentExecutions() { return maxConcurrentExecutions; }
        public void setMaxConcurrentExecutions(int v) { this.maxConcurrentExecutions = v; }
        public boolean isMcpEnabled() { return mcpEnabled; }
        public void setMcpEnabled(boolean v) { this.mcpEnabled = v; }
    }

    public static class OrchestrationConfig {
        private int defaultMaxIterations = 10;
        private long defaultTimeoutMs = 300_000;
        private int collaborativeMaxRounds = 3;
        private long collaborativeAgentTimeoutMs = 120_000;

        public int getDefaultMaxIterations() { return defaultMaxIterations; }
        public void setDefaultMaxIterations(int v) { this.defaultMaxIterations = v; }
        public long getDefaultTimeoutMs() { return defaultTimeoutMs; }
        public void setDefaultTimeoutMs(long v) { this.defaultTimeoutMs = v; }
        public int getCollaborativeMaxRounds() { return collaborativeMaxRounds; }
        public void setCollaborativeMaxRounds(int v) { this.collaborativeMaxRounds = Math.max(1, Math.min(v, 10)); }
        public long getCollaborativeAgentTimeoutMs() { return collaborativeAgentTimeoutMs; }
        public void setCollaborativeAgentTimeoutMs(long v) { this.collaborativeAgentTimeoutMs = v; }
    }

    public static class AgentConfig {
        private String model;
        private ReasoningMode reasoningMode;
        private Map<String, Object> modelParams = new HashMap<>();

        public String getModel() { return model; }
        public void setModel(String v) { this.model = v; }
        public ReasoningMode getReasoningMode() { return reasoningMode; }
        public void setReasoningMode(ReasoningMode v) { this.reasoningMode = v; }
        public Map<String, Object> getModelParams() { return modelParams; }
        public void setModelParams(Map<String, Object> v) { this.modelParams = v; }
    }

    public static class McpServerConfig {
        private String id;
        private String transport = "sse";
        private String url;
        private Map<String, String> headers = new HashMap<>();

        public String getId() { return id; }
        public void setId(String v) { this.id = v; }
        public String getTransport() { return transport; }
        public void setTransport(String v) { this.transport = v; }
        public String getUrl() { return url; }
        public void setUrl(String v) { this.url = v; }
        public Map<String, String> getHeaders() { return headers; }
        public void setHeaders(Map<String, String> v) { this.headers = v; }
    }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean v) { this.enabled = v; }
    public String getBasePackage() { return basePackage; }
    public void setBasePackage(String v) { this.basePackage = v; }
    public ModelConfig getModel() { return model; }
    public void setModel(ModelConfig v) { this.model = v; }
    public MemoryConfig getMemory() { return memory; }
    public void setMemory(MemoryConfig v) { this.memory = v; }
    public ReasoningConfig getReasoning() { return reasoning; }
    public void setReasoning(ReasoningConfig v) { this.reasoning = v; }
    public ToolConfig getTool() { return tool; }
    public void setTool(ToolConfig v) { this.tool = v; }
    public OrchestrationConfig getOrchestration() { return orchestration; }
    public void setOrchestration(OrchestrationConfig v) { this.orchestration = v; }
    public Map<String, AgentConfig> getAgents() { return agents; }
    public void setAgents(Map<String, AgentConfig> v) { this.agents = v; }
    public List<McpServerConfig> getMcpServers() { return mcpServers; }
    public void setMcpServers(List<McpServerConfig> v) { this.mcpServers = v; }
}
