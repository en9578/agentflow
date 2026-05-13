package com.agentflow.model.provider;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ReasoningContentCapture {

    private static final Logger log = LoggerFactory.getLogger(ReasoningContentCapture.class);
    private static final ThreadLocal<String> CAPTURE = new ThreadLocal<>();

    private ReasoningContentCapture() {}

    public static void clear() {
        CAPTURE.remove();
    }

    public static void set(String reasoningContent) {
        if (reasoningContent != null && !reasoningContent.isEmpty()) {
            CAPTURE.set(reasoningContent);
            log.debug("Reasoning content captured ({} chars)", reasoningContent.length());
        }
    }

    public static String get() {
        return CAPTURE.get();
    }

    public static String getAndClear() {
        String content = CAPTURE.get();
        CAPTURE.remove();
        return content;
    }
}