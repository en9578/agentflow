package com.agentflow.memory;

import com.agentflow.core.message.Message;

import java.util.List;

public class TokenCounter {

    public long estimateTokens(String text) {
        if (text == null || text.isEmpty()) return 0;
        int chineseChars = 0;
        for (char c : text.toCharArray()) {
            if (Character.UnicodeBlock.of(c) == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS) {
                chineseChars++;
            }
        }
        int otherChars = text.length() - chineseChars;
        return (long) Math.ceil(chineseChars / 1.5 + otherChars / 4.0);
    }

    public long countTokens(Message message) {
        return estimateTokens(message.getContent());
    }

    public long countTokens(List<Message> messages) {
        return messages.stream().mapToLong(this::countTokens).sum();
    }
}
