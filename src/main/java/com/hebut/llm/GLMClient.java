package com.hebut.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

public class GLMClient {
    private static final String API_URL = "https://open.bigmodel.cn/api/paas/v4/chat/completions";
    private static final String MODEL = "glm-4.7";
    private final String apiKey;
    private final OkHttpClient httpClient;

    public GLMClient(String apiKey, OkHttpClient httpClient) {
        this.apiKey = apiKey;
        this.httpClient = httpClient;
    }

    public GLMClient(String apiKey) {
        this.apiKey = apiKey;
        this.httpClient = new OkHttpClient.Builder()
                .connectTimeout(100, TimeUnit.SECONDS)
                .readTimeout(100, TimeUnit.SECONDS)
                .writeTimeout(100, TimeUnit.SECONDS)
                .build();
    }

    private final ObjectMapper mapper = new ObjectMapper(); // 创建 JSON 映射器

       public ChatResponse chat(List<Message> messages, List<com.hebut.tool.Tool> tools)
            throws IOException {
        // 构建请求体
        ObjectNode requestBody = mapper.createObjectNode(); // 创建 JSON 对象
        requestBody.put("model", MODEL);

        // 添加消息历史
        ArrayNode messagesArray = requestBody.putArray("messages"); // 创建 JSON 数组
        for (Message msg : messages) {
            ObjectNode msgNode = messagesArray.addObject();
            msgNode.put("role", msg.role());
            msgNode.put("content", msg.content());

            // 如果有工具调用，序列化 tool_calls
            if (msg.toolCalls() != null && !msg.toolCalls().isEmpty()) {
                ArrayNode toolCallsArray = msgNode.putArray("tool_calls");
                for (ToolCall tc : msg.toolCalls()) {
                    ObjectNode tcNode = toolCallsArray.addObject();
                    tcNode.put("id", tc.id());
                    tcNode.put("type", "function");
                    ObjectNode functionNode = tcNode.putObject("function");
                    functionNode.put("name", tc.function().name());
                    functionNode.put("arguments", tc.function().arguments());
                }
            }

            // 如果是工具结果，添加 tool_call_id
            if (msg.toolCallId() != null) {
                msgNode.put("tool_call_id", msg.toolCallId());
            }
        }

        // 添加工具定义
        if (tools != null && !tools.isEmpty()) {
            ArrayNode toolsArray = requestBody.putArray("tools");
            for (com.hebut.tool.Tool tool : tools) {
                ObjectNode toolNode = toolsArray.addObject();
                toolNode.put("type", "function");
                ObjectNode functionNode = toolNode.putObject("function");
                functionNode.put("name", tool.name());
                functionNode.put("description", tool.description());
                functionNode.set("parameters", tool.parameters());
            }
        }

        // 发送 HTTP 请求
        RequestBody body = RequestBody.create(
                requestBody.toString(),
                MediaType.parse("application/json")
        );

        Request request = new Request.Builder()
                .url(API_URL)
                .header("Authorization", "Bearer " + apiKey)
                .post(body)
                .build();

        // 解析响应
        try (Response response = httpClient.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                throw new IOException("Unexpected code " + response);
            }
            String responseBody = response.body().string();
            JsonNode root = mapper.readTree(responseBody);

            // 提取消息内容、工具调用等信息
            JsonNode choices = root.get("choices");
            if (choices == null || choices.isEmpty()) {
                return new ChatResponse("", null, null);
            }

            JsonNode messageNode = choices.get(0).get("message");
            String content = messageNode.has("content") ? messageNode.get("content").asText() : null;

            List<ToolCall> toolCalls = null;
            if (messageNode.has("tool_calls")) {
                toolCalls = new ArrayList<>();
                for (JsonNode tcNode : messageNode.get("tool_calls")) {
                    String id = tcNode.get("id").asText();
                    JsonNode funcNode = tcNode.get("function");
                    String name = funcNode.get("name").asText();
                    String arguments = funcNode.get("arguments").asText();
                    toolCalls.add(new ToolCall(id, new ToolCall.FunctionCall(name, arguments)));
                }
            }

            // 提取 Token 使用量
            ChatResponse.TokenUsage usage = null;
            if (root.has("usage")) {
                JsonNode usageNode = root.get("usage");
                int promptTokens = usageNode.path("prompt_tokens").asInt(0);
                int completionTokens = usageNode.path("completion_tokens").asInt(0);
                usage = new ChatResponse.TokenUsage(promptTokens, completionTokens);
            }

            return new ChatResponse(content, toolCalls, usage);
        }
    }
}

