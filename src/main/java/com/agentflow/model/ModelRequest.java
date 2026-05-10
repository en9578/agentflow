package com.agentflow.model;

import com.agentflow.core.ToolDefinition;
import com.agentflow.core.message.Message;

import java.util.List;
import java.util.Map;

public record ModelRequest(
    String model,
    List<Message> messages,
    List<ToolDefinition> tools,
    Map<String, Object> parameters
) {
    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private String model;
        private List<Message> messages;
        private List<ToolDefinition> tools;
        private Map<String, Object> parameters;

        public Builder model(String model) { this.model = model; return this; }
        public Builder messages(List<Message> messages) { this.messages = messages; return this; }
        public Builder tools(List<ToolDefinition> tools) { this.tools = tools; return this; }
        public Builder parameters(Map<String, Object> parameters) { this.parameters = parameters; return this; }
        public ModelRequest build() {
            return new ModelRequest(model, messages, tools, parameters);
        }
    }
}