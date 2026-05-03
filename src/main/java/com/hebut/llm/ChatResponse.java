package com.hebut.llm;

import java.util.List;

public record ChatResponse(String content, List<ToolCall> toolCalls, TokenUsage usage) {
    public boolean hasToolCalls() {
        return toolCalls != null && !toolCalls.isEmpty();
    }

    public record TokenUsage(int promptTokens, int completionTokens) {
    }
}
