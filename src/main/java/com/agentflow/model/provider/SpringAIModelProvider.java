package com.agentflow.model.provider;

import com.agentflow.core.exception.ModelException;
import com.agentflow.core.message.Message;
import com.agentflow.core.message.TokenUsage;
import com.agentflow.core.message.ToolCall;
import com.agentflow.model.ModelProvider;
import com.agentflow.model.ModelRequest;
import com.agentflow.model.ModelResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

public class SpringAIModelProvider implements ModelProvider {

    private static final Logger log = LoggerFactory.getLogger(SpringAIModelProvider.class);

    private final Object chatModel;
    private final String providerName;
    private final String defaultModel;
    private final List<String> supportedModels;

    public SpringAIModelProvider(Object chatModel, String providerName,
                                  String defaultModel, List<String> supportedModels) {
        this.chatModel = chatModel;
        this.providerName = providerName;
        this.defaultModel = defaultModel;
        this.supportedModels = supportedModels;
    }

    @Override
    public ModelResponse call(ModelRequest request) {
        try {
            var method = chatModel.getClass().getMethod("call",
                org.springframework.ai.chat.prompt.Prompt.class);

            List<org.springframework.ai.chat.messages.Message> springMessages = new ArrayList<>();
            for (Message msg : request.messages()) {
                springMessages.add(convertToSpringMessage(msg));
            }

            org.springframework.ai.chat.prompt.Prompt prompt =
                new org.springframework.ai.chat.prompt.Prompt(springMessages);
            org.springframework.ai.chat.model.ChatResponse chatResponse =
                (org.springframework.ai.chat.model.ChatResponse) method.invoke(chatModel, prompt);

            return convertFromSpringResponse(chatResponse);
        } catch (NoSuchMethodException e) {
            throw new ModelException("Spring AI ChatModel.call() method not found", e);
        } catch (Exception e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            throw new ModelException("Spring AI model call failed: " + cause.getMessage(), cause);
        }
    }

    private org.springframework.ai.chat.messages.Message convertToSpringMessage(Message msg) {
        return switch (msg.getRole()) {
            case SYSTEM -> new org.springframework.ai.chat.messages.SystemMessage(msg.getContent());
            case USER -> new org.springframework.ai.chat.messages.UserMessage(msg.getContent());
            case ASSISTANT -> new org.springframework.ai.chat.messages.AssistantMessage(msg.getContent());
            default -> new org.springframework.ai.chat.messages.UserMessage(msg.getContent());
        };
    }

    private ModelResponse convertFromSpringResponse(org.springframework.ai.chat.model.ChatResponse response) {
        if (response == null || response.getResult() == null) {
            return ModelResponse.text("", TokenUsage.empty(), defaultModel);
        }

        var generation = response.getResult();
        String content = generation.getOutput() != null ? generation.getOutput().getText() : "";

        TokenUsage usage = TokenUsage.empty();
        if (response.getMetadata() != null && response.getMetadata().getUsage() != null) {
            var springUsage = response.getMetadata().getUsage();
            usage = new TokenUsage(
                springUsage.getPromptTokens() != null ? springUsage.getPromptTokens().longValue() : 0,
                springUsage.getGenerationTokens() != null ? springUsage.getGenerationTokens().longValue() : 0,
                springUsage.getTotalTokens() != null ? springUsage.getTotalTokens().longValue() : 0,
                0, 0
            );
        }

        return ModelResponse.text(content != null ? content : "", usage, defaultModel);
    }

    @Override
    public boolean supports(String model) {
        return supportedModels.contains(model);
    }

    @Override
    public String getDefaultModel() { return defaultModel; }

    @Override
    public List<String> getSupportedModels() { return supportedModels; }

    @Override
    public String getProviderName() { return providerName; }
}
