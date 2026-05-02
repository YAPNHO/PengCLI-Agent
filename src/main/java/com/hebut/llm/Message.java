package com.hebut.llm;

import java.util.List;


public record Message(String role, String content, List<ToolCall> toolCalls, String toolCallId) {
    public static Message system(String content) {
        return new Message("system", content, null, null);
    }

    public static Message user(String content) {
        return new Message("user", content, null, null);
    }

    public static Message assistant(String content) {
        return new Message("assistant", content, null, null);
    }

    public static Message tool(String content, String toolCallId) {
        return new Message("tool", content, null, toolCallId);
    }

    public static Message assistant(String content, List<ToolCall> toolCalls) {
        return new Message("assistant", content, toolCalls, null);
    }
}


