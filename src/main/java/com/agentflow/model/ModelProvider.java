package com.agentflow.model;

import com.agentflow.core.exception.ModelException;

import java.util.List;

public interface ModelProvider {

    ModelResponse call(ModelRequest request);

    boolean supports(String model);

    String getDefaultModel();

    List<String> getSupportedModels();

    String getProviderName();
}
