package com.agentflow.model.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Set;

public class ReasoningContentInterceptor implements ClientHttpRequestInterceptor {

    private static final Logger log = LoggerFactory.getLogger(ReasoningContentInterceptor.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Set<String> DEEPSEEK_HOSTS = Set.of(
        "api.deepseek.com",
        "chat.deepseek.com"
    );

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body,
                                         ClientHttpRequestExecution execution) throws IOException {
        String url = request.getURI().toString();
        boolean isChatCompletion = url.contains("/chat/completions");

        if (!isChatCompletion) {
            return execution.execute(request, body);
        }

        boolean isDeepSeek = DEEPSEEK_HOSTS.stream()
            .anyMatch(host -> url.contains(host));

        ReasoningContentCapture.clear();

        byte[] modifiedBody = body;
        if (isDeepSeek) {
            modifiedBody = injectThinkingDisabled(body);
        }

        ClientHttpResponse response = execution.execute(request, modifiedBody);

        if (response.getStatusCode().is2xxSuccessful()) {
            try {
                byte[] responseBody = response.getBody().readAllBytes();
                String reasoningContent = extractReasoningContent(responseBody);
                if (reasoningContent != null) {
                    ReasoningContentCapture.set(reasoningContent);
                }
                return new BufferedClientHttpResponse(response, responseBody);
            } catch (Exception e) {
                log.debug("Failed to extract reasoning_content: {}", e.getMessage());
            }
        }

        return response;
    }

    private byte[] injectThinkingDisabled(byte[] body) {
        try {
            JsonNode root = MAPPER.readTree(body);
            if (root instanceof ObjectNode objectNode) {
                if (!objectNode.has("thinking") || objectNode.get("thinking").isNull()) {
                    ObjectNode thinking = objectNode.putObject("thinking");
                    thinking.put("type", "disabled");
                    return MAPPER.writeValueAsBytes(objectNode);
                }
            }
        } catch (Exception e) {
            log.trace("Failed to inject thinking disabled: {}", e.getMessage());
        }
        return body;
    }

    private String extractReasoningContent(byte[] responseBody) {
        try {
            JsonNode root = MAPPER.readTree(responseBody);
            JsonNode choices = root.get("choices");
            if (choices != null && choices.isArray() && choices.size() > 0) {
                JsonNode message = choices.get(0).get("message");
                if (message != null) {
                    JsonNode reasoning = message.get("reasoning_content");
                    if (reasoning != null && !reasoning.isNull()) {
                        return reasoning.asText();
                    }
                }
            }
        } catch (Exception e) {
            log.trace("JSON parse failed in reasoning extraction: {}", e.getMessage());
        }
        return null;
    }

    private static class BufferedClientHttpResponse implements ClientHttpResponse {

        private final ClientHttpResponse delegate;
        private final byte[] body;

        BufferedClientHttpResponse(ClientHttpResponse delegate, byte[] body) {
            this.delegate = delegate;
            this.body = body;
        }

        @Override
        public HttpStatusCode getStatusCode() throws IOException {
            return delegate.getStatusCode();
        }

        @Override
        public String getStatusText() throws IOException {
            return delegate.getStatusText();
        }

        @Override
        public void close() {
            delegate.close();
        }

        @Override
        public InputStream getBody() {
            return new ByteArrayInputStream(body);
        }

        @Override
        public HttpHeaders getHeaders() {
            return delegate.getHeaders();
        }
    }
}
