package com.agentflow.model.provider;

import com.agentflow.core.exception.ModelException;
import com.agentflow.core.message.Message;
import com.agentflow.core.message.TokenUsage;
import com.agentflow.core.message.ToolCall;
import com.agentflow.model.ModelProvider;
import com.agentflow.model.ModelRequest;
import com.agentflow.model.ModelResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.function.FunctionCallback;
import org.springframework.ai.model.tool.ToolCallingChatOptions;

import java.util.*;

public class SpringAIModelProvider implements ModelProvider {

    private static final Logger log = LoggerFactory.getLogger(SpringAIModelProvider.class);

    private final ChatModel chatModel;
    private final String providerName;
    private final String defaultModel;
    private final List<String> supportedModels;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public SpringAIModelProvider(ChatModel chatModel, String providerName,
                                  String defaultModel, List<String> supportedModels) {
        this.chatModel = chatModel;
        this.providerName = providerName;
        this.defaultModel = defaultModel;
        this.supportedModels = supportedModels;
    }

    @Override
    public ModelResponse call(ModelRequest request) {
        try {
            List<org.springframework.ai.chat.messages.Message> springMessages = new ArrayList<>();
            for (Message msg : request.messages()) {
                springMessages.add(convertToSpringMessage(msg));
            }

            Prompt prompt;
            List<com.agentflow.core.ToolDefinition> agentTools = request.tools();
            if (agentTools != null && !agentTools.isEmpty()) {
                List<FunctionCallback> callbacks = new ArrayList<>();
                for (com.agentflow.core.ToolDefinition toolDef : agentTools) {
                    callbacks.add(new AgentFlowFunctionCallback(toolDef));
                }
                prompt = new Prompt(springMessages,
                    ToolCallingChatOptions.builder()
                        .toolCallbacks(callbacks)
                        .internalToolExecutionEnabled(false)
                        .build());
            } else {
                prompt = new Prompt(springMessages);
            }

            ChatResponse chatResponse = chatModel.call(prompt);

            String reasoningContent = ReasoningContentCapture.getAndClear();

            return convertFromSpringResponse(chatResponse, reasoningContent);
        } catch (Exception e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            throw new ModelException("Spring AI model call failed: " + cause.getMessage(), cause);
        }
    }

    private org.springframework.ai.chat.messages.Message convertToSpringMessage(Message msg) {
        return switch (msg.getRole()) {
            case SYSTEM -> new org.springframework.ai.chat.messages.SystemMessage(msg.getContent());
            case USER -> new org.springframework.ai.chat.messages.UserMessage(msg.getContent());
            case ASSISTANT -> {
                List<ToolCall> toolCalls = msg.getToolCalls();
                String reasoningContent = msg.getReasoningContent();

                Map<String, Object> msgMeta = new HashMap<>();
                if (reasoningContent != null && !reasoningContent.isEmpty()) {
                    msgMeta.put("reasoning_content", reasoningContent);
                }

                if (toolCalls.isEmpty()) {
                    yield new AssistantMessage(msg.getContent(), msgMeta);
                }
                List<AssistantMessage.ToolCall> springToolCalls = new ArrayList<>();
                for (ToolCall tc : toolCalls) {
                    String argsJson;
                    try {
                        argsJson = objectMapper.writeValueAsString(tc.arguments());
                    } catch (Exception e) {
                        argsJson = "{}";
                    }
                    springToolCalls.add(
                        new AssistantMessage.ToolCall(tc.id(), "function", tc.functionName(), argsJson));
                }
                yield new AssistantMessage(msg.getContent(), msgMeta, springToolCalls);
            }
            case TOOL -> {
                String toolCallId = msg.getToolCallId();
                if (toolCallId == null) {
                    toolCallId = msg.getId();
                }
                String toolName = msg.getToolName();
                if (toolName == null) {
                    toolName = "unknown";
                }
                ToolResponseMessage.ToolResponse response =
                    new ToolResponseMessage.ToolResponse(toolCallId, toolName, msg.getContent());
                yield new ToolResponseMessage(List.of(response), Map.of());
            }
            default -> new org.springframework.ai.chat.messages.UserMessage(msg.getContent());
        };
    }

    private ModelResponse convertFromSpringResponse(ChatResponse response, String reasoningContent) {
        if (response == null || response.getResult() == null) {
            return ModelResponse.text("", TokenUsage.empty(), defaultModel);
        }

        Generation generation = response.getResult();
        var output = generation.getOutput();

        List<ToolCall> toolCalls = new ArrayList<>();
        if (output instanceof AssistantMessage) {
            AssistantMessage assistantMsg = (AssistantMessage) output;
            List<AssistantMessage.ToolCall> springToolCalls = assistantMsg.getToolCalls();
            if (springToolCalls != null && !springToolCalls.isEmpty()) {
                for (AssistantMessage.ToolCall stc : springToolCalls) {
                    Map<String, Object> args;
                    try {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> parsed = objectMapper.readValue(stc.arguments(), Map.class);
                        args = parsed;
                    } catch (Exception e) {
                        args = Map.of();
                    }
                    toolCalls.add(new ToolCall(stc.id(), stc.name(), args));
                }
            }
        }

        String content = output.getText() != null ? output.getText() : "";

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

        Map<String, Object> metadata = new HashMap<>();
        if (reasoningContent != null && !reasoningContent.isEmpty()) {
            metadata.put("reasoning_content", reasoningContent);
            log.debug("Model returned reasoning content ({} chars)", reasoningContent.length());
        }

        if (!toolCalls.isEmpty()) {
            log.debug("Model returned {} tool calls", toolCalls.size());
            return new ModelResponse(content, toolCalls, usage, defaultModel, "tool_calls", metadata);
        }
        return new ModelResponse(content, List.of(), usage, defaultModel, "stop", metadata);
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

    private static class AgentFlowFunctionCallback implements FunctionCallback {

        private final com.agentflow.core.ToolDefinition toolDef;

        AgentFlowFunctionCallback(com.agentflow.core.ToolDefinition toolDef) {
            this.toolDef = toolDef;
        }

        @Override
        public String getName() {
            return toolDef.getName();
        }

        @Override
        public String getDescription() {
            return toolDef.getDescription();
        }

        @Override
        public String getInputTypeSchema() {
            StringBuilder sb = new StringBuilder();
            sb.append("{\"type\":\"object\",\"properties\":{");
            var params = toolDef.getParameters();
            boolean first = true;
            for (var p : params) {
                if (!first) sb.append(",");
                first = false;
                sb.append("\"").append(p.name()).append("\":{");
                sb.append("\"type\":\"");
                sb.append(switch (p.type()) {
                    case STRING -> "string";
                    case NUMBER -> "number";
                    case BOOLEAN -> "boolean";
                    default -> "string";
                });
                sb.append("\"");
                if (p.description() != null && !p.description().isEmpty()) {
                    sb.append(",\"description\":\"").append(p.description()).append("\"");
                }
                sb.append("}");
            }
            sb.append("}}");
            return sb.toString();
        }

        @Override
        public String call(String toolInput) {
            return "Tool execution delegated to AgentFlow framework";
        }
    }
}