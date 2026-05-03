package com.hebut.agent;

import com.hebut.llm.ChatResponse;
import com.hebut.llm.GLMClient;
import com.hebut.llm.Message;
import com.hebut.llm.ToolCall;
import com.hebut.tool.ToolRegistry;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public class Agent {
    private static final String SYSTEM_PROMPT = """
            你是一个智能编程助手，可以帮助用户完成各种任务。
            
            你可以使用以下工具来完成任务：
            1. read_file - 读取文件内容
            2. write_file - 写入文件内容
            3. list_dir - 列出目录内容
            4. execute_command - 执行Shell命令
            5. create_project - 创建新项目结构
            
            当需要操作文件、执行命令或创建项目时，请使用工具调用。
            使用工具后，根据工具返回的结果继续思考下一步行动。
            
            请用中文回复用户。
            """;
    private final GLMClient llmClient;
    private final ToolRegistry toolRegistry;
    private final List<Message> conversationHistory;
    private static final int MAX_ITERATIONS = 10;

    public Agent(String apiKey) {
        this.llmClient = new GLMClient(apiKey);
        this.toolRegistry = new ToolRegistry();
        this.conversationHistory = new ArrayList<>();

        // 添加系统提示
        conversationHistory.add(Message.system(SYSTEM_PROMPT));
    }

    public String run(String userInput) {
        // 添加用户输入
        conversationHistory.add(Message.user(userInput));

        int iteration = 0;
        int totalPromptTokens = 0;
        int totalCompletionTokens = 0;
        
        while (iteration < MAX_ITERATIONS) {
            iteration++;

            try {
                // 显示思考中状态
                System.out.print(" 思考中...");
                
                // 调用 LLM
                ChatResponse response = llmClient.chat(
                        conversationHistory,
                        toolRegistry.getToolDefinitions()
                );

                // 清除思考中提示
                System.out.println("\r\r");
                
                // 累加 Token 使用量
                if (response.usage() != null) {
                    totalPromptTokens += response.usage().promptTokens();
                    totalCompletionTokens += response.usage().completionTokens();
                }

                // 如果有工具调用
                if (response.hasToolCalls()) {
                    // 记录助手消息
                    conversationHistory.add(
                            Message.assistant(response.content(), response.toolCalls())
                    );

                    // 执行每个工具调用
                    for (ToolCall toolCall : response.toolCalls()) {
                        // 输出调用的具体工具和参数
                        System.out.println("🔧 调用工具: " + toolCall.function().name());
                        System.out.println("   参数: " + toolCall.function().arguments());
                        
                        String result = toolRegistry.executeTool(
                                toolCall.function().name(),
                                toolCall.function().arguments()
                        );

                        // 记录工具结果
                        conversationHistory.add(
                                Message.tool(result, toolCall.id())
                        );
                    }
                    // 继续循环，让 LLM 根据结果继续思考
                    continue;
                } else {
                    // 没有工具调用，任务完成
                    conversationHistory.add(
                            Message.assistant(response.content())
                    );
                    
                    // 显示最终 Token 总量
                    System.out.println(" Token使用总量：输入=" + totalPromptTokens +
                            ", 输出=" + totalCompletionTokens);
                    
                    return response.content();
                }
            } catch (IOException e) {
                return "调用模型失败: " + e.getMessage();
            }
        }

        return "达到最大迭代次数限制";
    }

    public void clearHistory() {
        // 保留系统提示，清空其他对话历史
        conversationHistory.clear();
        conversationHistory.add(Message.system(SYSTEM_PROMPT));
    }
}
