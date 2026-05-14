package com.agentflow.model;

import com.agentflow.core.exception.ModelException;
import com.agentflow.core.exception.ModelNotFoundException;
import com.agentflow.core.message.Message;
import com.agentflow.core.message.TokenUsage;
import com.agentflow.core.message.ToolCall;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class ModelRouter {

    private static final Logger log = LoggerFactory.getLogger(ModelRouter.class);

    private final List<ModelProvider> providers;
    private final Map<String, ModelProvider> modelProviderMap;
    private final Map<String, FallbackConfig> fallbackConfigs;
    private final String defaultModel;

    public record FallbackConfig(List<String> fallbackModels, int maxRetries, long retryDelayMs) {
        public static FallbackConfig defaults() {
            return new FallbackConfig(List.of(), 3, 1000);
        }
    }

    public ModelRouter(List<ModelProvider> providers) {
        this(providers, null);
    }

    public ModelRouter(List<ModelProvider> providers, String defaultModel) {
        this.providers = providers != null ? new ArrayList<>(providers) : new ArrayList<>();
        this.defaultModel = defaultModel;
        this.modelProviderMap = new ConcurrentHashMap<>();
        this.fallbackConfigs = new ConcurrentHashMap<>();
        for (ModelProvider provider : this.providers) {
            for (String model : provider.getSupportedModels()) {
                modelProviderMap.put(model, provider);
            }
        }
    }

    public ModelResponse route(ModelRequest request) {
        String model = request.model();
        FallbackConfig config = fallbackConfigs.getOrDefault(model, FallbackConfig.defaults());

        ModelProvider provider = modelProviderMap.get(model);
        if (provider == null) {
            provider = providers.stream()
                .filter(p -> p.supports(model))
                .findFirst()
                .orElseThrow(() -> new ModelNotFoundException(
                    "No provider found for model: " + model));
        }

        Exception lastException = null;
        for (int attempt = 0; attempt <= config.maxRetries(); attempt++) {
            try {
                return provider.call(request);
            } catch (ModelException e) {
                lastException = e;
                log.warn("Model call failed (attempt {}/{}): {} - {}",
                    attempt + 1, config.maxRetries() + 1, model, e.getMessage());

                if (attempt < config.fallbackModels().size()) {
                    String fallbackModel = config.fallbackModels().get(attempt);
                    log.info("Trying fallback model: {}", fallbackModel);
                    ModelProvider fallbackProvider = modelProviderMap.get(fallbackModel);
                    if (fallbackProvider != null) {
                        try {
                            ModelRequest fallbackRequest = new ModelRequest(
                                fallbackModel, request.messages(), request.tools(), request.parameters());
                            return fallbackProvider.call(fallbackRequest);
                        } catch (Exception fe) {
                            lastException = new ModelException(fe.getMessage(), fe);
                        }
                    }
                }

                if (attempt < config.maxRetries()) {
                    try {
                        Thread.sleep(config.retryDelayMs());
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw new ModelException("Interrupted during retry", ie);
                    }
                }
            }
        }

        throw new ModelException("All retries exhausted for model: " + model, lastException);
    }

    public void registerProvider(ModelProvider provider) {
        providers.add(provider);
        for (String model : provider.getSupportedModels()) {
            modelProviderMap.put(model, provider);
        }
    }

    public void configureFallback(String model, FallbackConfig config) {
        fallbackConfigs.put(model, config);
    }

    public List<String> getAvailableModels() {
        return new ArrayList<>(modelProviderMap.keySet());
    }

    public String getDefaultModel() {
        if (defaultModel != null && !defaultModel.isEmpty()) {
            return defaultModel;
        }
        List<String> available = getAvailableModels();
        return available.isEmpty() ? "mock-model" : available.get(0);
    }
}
