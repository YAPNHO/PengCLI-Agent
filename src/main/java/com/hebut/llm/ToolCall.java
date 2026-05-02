package com.hebut.llm;

import java.util.List;

public record ToolCall(String id, FunctionCall function) {
    public record FunctionCall(String name, String arguments) {
    }
}
