package com.hebut.tool;

import java.io.IOException;
import java.util.Map;

@FunctionalInterface
public interface ToolExecutor {
    String execute(Map<String, String> args) throws IOException;
}
