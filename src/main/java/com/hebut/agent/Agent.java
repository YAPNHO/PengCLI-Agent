package com.hebut.agent;

import com.hebut.llm.ChatResponse;
import com.hebut.llm.GLMClient;
import com.hebut.llm.Message;
import com.hebut.llm.ToolCall;
import com.hebut.memory.MemoryEntry;
import com.hebut.memory.MemoryManager;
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
    private final MemoryManager memoryManager;
    private static final int MAX_ITERATIONS = 10;

    public Agent(GLMClient llmClient) {
        this(llmClient, null);
    }

    public Agent(GLMClient llmClient, MemoryManager memoryManager) {
        this.llmClient = llmClient;
        this.toolRegistry = new ToolRegistry();
        this.conversationHistory = new ArrayList<>();
        this.memoryManager = memoryManager != null ? memoryManager : new MemoryManager(llmClient);

        // 添加系统提示
        conversationHistory.add(Message.system(SYSTEM_PROMPT));
        
        // 启动时加载长期记忆并注入到 system prompt
        injectLongTermMemory();
    }

    public Agent(String apiKey) {
        this(new GLMClient(apiKey));
    }

    public String run(String userInput) {
        // 1. 存入短期记忆（自动检查压缩）
        memoryManager.addUserMessage(userInput);

        // 2. 检索相关长期记忆，注入到 system prompt
        String memoryContext = memoryManager.buildContextForQuery(userInput, 500);
        if (!memoryContext.isEmpty()) {
            updateSystemPromptWithMemory(memoryContext);
        }

        // 3. 添加用户输入到历史（保持原文，不污染 user message）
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
                    
                    // 记录到记忆系统
                    memoryManager.recordTokenUsage(
                            response.usage().promptTokens(),
                            response.usage().completionTokens());
                }

                // 检查是否需要压缩
                memoryManager.checkAndCompress();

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

                        // 记录工具结果到对话历史
                        conversationHistory.add(
                                Message.tool(result, toolCall.id())
                        );
                        
                        // 存储工具结果到记忆系统（自动检查压缩）
                        memoryManager.addToolResult(toolCall.function().name(), result);
                    }
                    // 继续循环，让 LLM 根据结果继续思考
                    continue;
                } else {
                    // 没有工具调用，任务完成
                    conversationHistory.add(
                            Message.assistant(response.content())
                    );
                    
                    // 存储助手回复到记忆系统（自动检查压缩）
                    memoryManager.addAssistantMessage(response.content());
                    
                    // 记录 Token 使用量
                    memoryManager.recordTokenUsage(totalPromptTokens, totalCompletionTokens);
                    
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

    /**
     * 更新 system prompt，注入记忆上下文
     * 注意：记忆上下文注入到 system prompt 而非 user message，
     * 避免 LLM 将记忆内容误认为用户指令
     */
    private void updateSystemPromptWithMemory(String memoryContext) {
        if (memoryContext == null || memoryContext.isEmpty()) {
            // 恢复原始 system prompt
            conversationHistory.set(0, Message.system(SYSTEM_PROMPT));
        } else {
            String enrichedPrompt = SYSTEM_PROMPT + "\n" + memoryContext;
            conversationHistory.set(0, Message.system(enrichedPrompt));
        }
    }

    /**
     * 启动时注入所有长期记忆到 system prompt
     */
    private void injectLongTermMemory() {
        List<MemoryEntry> longTermMemories = memoryManager.getLongTermMemory().getAllEntries();
        if (longTermMemories.isEmpty()) {
            return;
        }
        
        StringBuilder sb = new StringBuilder();
        sb.append("\n\n=== 用户长期记忆 ===\n");
        for (MemoryEntry entry : longTermMemories) {
            sb.append("- ").append(entry.getContent()).append("\n");
        }
        sb.append("======================\n");
        
        String enrichedPrompt = SYSTEM_PROMPT + sb.toString();
        conversationHistory.set(0, Message.system(enrichedPrompt));
        System.out.println("✅ 已加载 " + longTermMemories.size() + " 条长期记忆");
    }

    public void clearHistory() {
        // 先提取关键事实到长期记忆
        memoryManager.extractAndStoreFacts();
        
        // 再清空短期记忆和对话历史
        conversationHistory.clear();
        conversationHistory.add(Message.system(SYSTEM_PROMPT));
        memoryManager.getConversationMemory().clear();
    }

    /**
     * 清空对话历史（不提取事实，用于外部已提取的情况）
     */
    public void clearHistoryWithoutExtract() {
        // 只清空短期记忆和对话历史
        conversationHistory.clear();
        conversationHistory.add(Message.system(SYSTEM_PROMPT));
        memoryManager.getConversationMemory().clear();
    }

    /**
     * 手动保存事实到长期记忆
     */
    public void saveFact(String fact) {
        memoryManager.getLongTermMemory().store(
            new MemoryEntry(fact, MemoryEntry.MemoryType.FACT, 
                java.util.Map.of("source", "manual"))
        );
        System.out.println("✅ 已保存事实到长期记忆: " + fact);
    }
}
