package com.agentflow.config;

import com.agentflow.core.Agent;
import com.agentflow.core.ToolDefinition;
import com.agentflow.core.annotation.ReasoningMode;
import com.agentflow.core.registry.AgentRegistry;
import com.agentflow.core.registry.AgentScanner;
import com.agentflow.core.registry.InMemoryAgentRegistry;
import com.agentflow.core.registry.InMemoryToolRegistry;
import com.agentflow.core.registry.ToolRegistry;
import com.agentflow.memory.*;
import com.agentflow.memory.ConversationMemory.ConversationMemoryConfig;
import com.agentflow.memory.store.InMemoryMemoryStore;
import com.agentflow.memory.store.MemoryStore;
import com.agentflow.model.ModelProvider;
import com.agentflow.model.ModelRouter;
import com.agentflow.model.provider.DeepSeekReasoningInterceptor;
import com.agentflow.model.provider.SpringAIModelProvider;
import com.agentflow.orchestration.OrchestratorFactory;
import com.agentflow.reasoning.ReasoningLoop;
import com.agentflow.reasoning.direct.DirectCallReasoningLoop;
import com.agentflow.reasoning.planexecute.PlanExecuteReasoningLoop;
import com.agentflow.reasoning.planexecute.PlanExecuteReasoningLoop.PlanExecuteConfig;
import com.agentflow.reasoning.ReActReasoningLoop;
import com.agentflow.reasoning.ReActReasoningLoop.ReActConfig;
import com.agentflow.tool.ToolExecutor;
import com.agentflow.tool.ToolSecurityManager;
import com.agentflow.tool.mcp.MCPToolProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

@AutoConfiguration
@EnableConfigurationProperties(AgentFlowProperties.class)
@ConditionalOnProperty(prefix = "agentflow", name = "enabled", havingValue = "true", matchIfMissing = true)
public class AgentFlowAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(AgentFlowAutoConfiguration.class);

    @Bean
    @ConditionalOnMissingBean
    public AgentRegistry agentRegistry() {
        log.info("Creating InMemoryAgentRegistry");
        return new InMemoryAgentRegistry();
    }

    @Bean
    @ConditionalOnMissingBean
    public ToolRegistry toolRegistry() {
        log.info("Creating InMemoryToolRegistry");
        return new InMemoryToolRegistry();
    }

    @Bean
    @ConditionalOnMissingBean
    public MemoryStore memoryStore(AgentFlowProperties properties) {
        log.info("Creating InMemoryMemoryStore");
        return new InMemoryMemoryStore();
    }

    @Bean
    @ConditionalOnMissingBean
    public Blackboard blackboard() {
        log.info("Creating InMemoryBlackboard");
        return new InMemoryBlackboard();
    }

    @Bean
    @ConditionalOnMissingBean
    public Memory conversationMemory(MemoryStore memoryStore, AgentFlowProperties properties) {
        ConversationMemoryConfig config = new ConversationMemoryConfig(
            properties.getMemory().getMaxMessages(),
            properties.getMemory().getMaxTokenBudget(),
            properties.getMemory().getWindowSize(),
            properties.getMemory().isAutoCompress(),
            properties.getMemory().getCompressThreshold(),
            2048, "", 0.8
        );
        log.info("Creating ConversationMemory with config: maxMessages={}, windowSize={}",
            config.maxMessages(), config.windowSize());
        return new ConversationMemory(memoryStore, config);
    }

    @Bean
    @ConditionalOnMissingBean
    public ToolSecurityManager toolSecurityManager(AgentFlowProperties properties) {
        ToolSecurityManager manager = new ToolSecurityManager();
        manager.setDefaultAllow(properties.getTool().isDefaultAllow());
        return manager;
    }

    @Bean
    @ConditionalOnMissingBean
    public ModelRouter modelRouter(List<ModelProvider> providers) {
        log.info("Creating ModelRouter with {} providers", providers.size());
        return new ModelRouter(providers);
    }

    @Bean
    @ConditionalOnMissingBean
    public ToolExecutor toolExecutor(ToolRegistry toolRegistry, ToolSecurityManager securityManager) {
        return new ToolExecutor(toolRegistry, securityManager);
    }

    @Bean
    @ConditionalOnMissingBean(ReActReasoningLoop.class)
    public ReActReasoningLoop reactReasoningLoop(ModelRouter modelRouter, ToolExecutor toolExecutor,
                                                  AgentFlowProperties properties) {
        ReActConfig reActConfig = new ReActConfig(
            properties.getReasoning().getReactMaxIterations(),
            60_000, true, null,
            ReActReasoningLoop.ReActFormat.NATIVE_FUNCTION_CALL, false
        );
        return new ReActReasoningLoop(modelRouter, toolExecutor, reActConfig);
    }

    @Bean
    @ConditionalOnMissingBean(PlanExecuteReasoningLoop.class)
    public PlanExecuteReasoningLoop planExecuteReasoningLoop(ModelRouter modelRouter, ToolExecutor toolExecutor,
                                                               AgentFlowProperties properties) {
        PlanExecuteConfig planConfig = new PlanExecuteConfig(
            properties.getReasoning().getPlanExecuteMaxSteps(),
            properties.getReasoning().getPlanExecuteMaxReplans(),
            120_000, 0.7
        );
        return new PlanExecuteReasoningLoop(modelRouter, toolExecutor, planConfig);
    }

    @Bean
    @ConditionalOnMissingBean(DirectCallReasoningLoop.class)
    public DirectCallReasoningLoop directCallReasoningLoop(ModelRouter modelRouter) {
        return new DirectCallReasoningLoop(modelRouter);
    }

    @Bean
    @ConditionalOnMissingBean
    public OrchestratorFactory orchestratorFactory(AgentRegistry agentRegistry, AgentFlowProperties properties) {
        return new OrchestratorFactory(agentRegistry, properties);
    }

    @Bean
    @ConditionalOnMissingBean
    public MCPToolProvider mcpToolProvider() {
        return new MCPToolProvider();
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentScanner agentScanner(AgentRegistry registry, ToolRegistry toolRegistry) {
        return new AgentScanner(registry, toolRegistry);
    }

    @Configuration
    @ConditionalOnClass(ChatModel.class)
    public static class SpringAIIntegrationConfig {

        @Bean
        public ModelProvider springAIModelProvider(ObjectProvider<ChatModel> chatModelProvider, AgentFlowProperties properties) {
            ChatModel chatModel = chatModelProvider.getIfAvailable();
            if (chatModel == null) {
                log.info("No ChatModel bean available, skipping SpringAIModelProvider creation");
                return null;
            }
            String defaultModel = properties.getModel().getDefaultModel();
            List<String> supportedModels = List.of(defaultModel);
            log.info("Creating SpringAIModelProvider with default model: {}", defaultModel);
            return new SpringAIModelProvider(chatModel, "spring-ai", defaultModel, supportedModels);
        }

        @Bean
        public org.springframework.boot.web.client.RestClientCustomizer reasoningContentRestClientCustomizer(
                ObjectProvider<org.springframework.ai.autoconfigure.openai.OpenAiConnectionProperties> connectionProperties) {
            return builder -> {
                var props = connectionProperties.getIfAvailable();
                String baseUrl = props != null ? props.getBaseUrl() : "https://api.openai.com";
                builder.requestInterceptor(new DeepSeekReasoningInterceptor(baseUrl));
                log.debug("Registered DeepSeek reasoning content interceptor for base URL: {}", baseUrl);
            };
        }
    }
}
