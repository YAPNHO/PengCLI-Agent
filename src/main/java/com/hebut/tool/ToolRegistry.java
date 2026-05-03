package com.hebut.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class ToolRegistry {
    private final Map<String, Tool> tools = new HashMap<>();
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ToolRegistry() {
        registerFileTools();
        registerShellTools();
        registerCodeTools();
    }

    private void registerFileTools() {
        // read_file 工具
        tools.put("read_file", new Tool(
                "read_file",
                "读取文件内容，用于查看代码、配置文件等",
                createParameters(new Param("path", "string", "文件路径", true)),
                args -> {
                    String path = args.get("path");
                    try {
                        String content = Files.readString(Path.of(path));
                        return "文件内容:\n" + content;
                    } catch (IOException e) {
                        return "读取文件失败: " + e.getMessage();
                    }
                }
        ));

        tools.put("write_file", new Tool(
                "write_file",
                "写入文件内容",
                createParameters(
                        new Param("path", "string", "文件路径", true),
                        new Param("content", "string", "文件内容", true)
                ),
                args -> {
                    String path = args.get("path");
                    String content = args.get("content");
                    Files.writeString(Path.of(path), content);
                    return "文件已写入: " + path;
                }
        ));
    }

    private void registerShellTools() {
        // execute_command 工具
        tools.put("execute_command", new Tool(
                "execute_command",
                "执行Shell命令，用于编译、运行、Git操作等",
                createParameters(new Param("command", "string", "要执行的命令", true)),
                args -> {
                    String command = args.get("command");
                    try {
                        // Windows 使用 cmd.exe，Linux/Mac 使用 bash
                        String os = System.getProperty("os.name").toLowerCase();
                        ProcessBuilder pb;
                        if (os.contains("win")) {
                            pb = new ProcessBuilder("cmd.exe", "/c", command);
                        } else {
                            pb = new ProcessBuilder("bash", "-c", command);
                        }
                        pb.redirectErrorStream(true);
                        Process process = pb.start();

                        // 读取命令输出
                        StringBuilder output = new StringBuilder();
                        try (BufferedReader reader = new BufferedReader(
                                new InputStreamReader(process.getInputStream()))) {
                            String line;
                            while ((line = reader.readLine()) != null) {
                                output.append(line).append("\n");
                            }
                        }

                        int exitCode = process.waitFor();
                        return String.format("命令执行完成 (exit code: %d)\n%s",
                                exitCode, output);
                    } catch (Exception e) {
                        return "执行命令失败: " + e.getMessage();
                    }
                }
        ));
    }

    private void registerCodeTools() {
        // TODO: 注册代码相关工具
    }

    private JsonNode createParameters(Param... params) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("type", "object");

        ObjectNode properties = objectMapper.createObjectNode();
        ArrayNode required = objectMapper.createArrayNode();

        for (Param param : params) {
            ObjectNode paramNode = objectMapper.createObjectNode();
            paramNode.put("type", param.type());
            paramNode.put("description", param.description());
            properties.set(param.name(), paramNode);

            if (param.required()) {
                required.add(param.name());
            }
        }

        root.set("properties", properties);
        root.set("required", required);

        return root;
    }

    public Map<String, Tool> getTools() {
        return tools;
    }

    public List<Tool> getToolDefinitions() {
        return new ArrayList<>(tools.values());
    }

    public String executeTool(String name, String argumentsJson) {
        Tool tool = tools.get(name);
        if (tool == null) {
            return "错误：未找到工具 " + name;
        }
        try {
            // 将 JSON 字符串转换为 Map<String, String>
            JsonNode argsNode = objectMapper.readTree(argumentsJson);
            Map<String, String> args = new HashMap<>();
            argsNode.fields().forEachRemaining(entry ->
                    args.put(entry.getKey(), entry.getValue().asText())
            );
            return tool.executor().execute(args);
        } catch (Exception e) {
            return "执行工具失败: " + e.getMessage();
        }
    }
}
