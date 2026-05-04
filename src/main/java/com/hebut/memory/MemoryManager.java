package com.hebut.memory;

import com.hebut.llm.GLMClient;

import java.util.List;

/**
 * MemoryManager - 记忆系统的门面类，统一管理所有记忆组件
 */
public class MemoryManager {
    private final ConversationMemory conversationMemory;
    private final LongTermMemory longTermMemory;
    private final ContextCompressor contextCompressor;
    private final TokenBudget tokenBudget;
    private final MemoryRetriever memoryRetriever;

    public MemoryManager(GLMClient llmClient) {
        this(llmClient, 200000);
    }

    public MemoryManager(GLMClient llmClient, int contextWindow) {
        this.conversationMemory = new ConversationMemory(
                contextWindow - 500 - 800 - 2000);
        this.longTermMemory = new LongTermMemory();
        this.tokenBudget = new TokenBudget(
                contextWindow, 500, 800, 2000);
        this.contextCompressor = new ContextCompressor(llmClient);
        this.memoryRetriever = new MemoryRetriever(conversationMemory, longTermMemory);
    }

    /**
     * 存储用户消息到短期记忆（自动检查是否需要压缩）
     */
    public void addUserMessage(String content) {
        MemoryEntry entry = new MemoryEntry(content, MemoryEntry.MemoryType.CONVERSATION);
        conversationMemory.store(entry);
        compressIfNeeded();  // 自动检查是否需要压缩
    }

    /**
     * 存储助手回复到短期记忆（自动检查是否需要压缩）
     */
    public void addAssistantMessage(String content) {
        MemoryEntry entry = new MemoryEntry(content, MemoryEntry.MemoryType.CONVERSATION);
        conversationMemory.store(entry);
        compressIfNeeded();  // 自动检查是否需要压缩
    }

    /**
     * 存储工具执行结果到短期记忆（自动检查是否需要压缩）
     */
    public void addToolResult(String toolName, String result) {
        MemoryEntry entry = new MemoryEntry(
            String.format("[工具: %s] %s", toolName, result),
            MemoryEntry.MemoryType.TOOL_RESULT
        );
        conversationMemory.store(entry);
        compressIfNeeded();  // 自动检查是否需要压缩
    }

    /**
     * 通用消息存储方法（保留以兼容现有代码）
     */
    public void storeMessage(String content, MemoryEntry.MemoryType type) {
        MemoryEntry entry = new MemoryEntry(content, type);
        conversationMemory.store(entry);
        compressIfNeeded();  // 自动检查是否需要压缩
    }

    /**
     * 检索相关记忆
     */
    public List<MemoryEntry> retrieveRelevant(String query) {
        return memoryRetriever.retrieve(query);
    }

    /**
     * 构建查询的上下文文本（用于注入到 system prompt）
     * @param query 用户查询
     * @param maxTokens 最大 token 数限制
     * @return 格式化的记忆上下文字符串
     */
    public String buildContextForQuery(String query, int maxTokens) {
        List<MemoryEntry> relevantMemories = retrieveRelevant(query);
        if (relevantMemories == null || relevantMemories.isEmpty()) {
            return "";
        }
        
        StringBuilder sb = new StringBuilder();
        sb.append("\n\n=== 相关记忆上下文 ===\n");
        
        int currentTokens = 0;
        for (int i = 0; i < relevantMemories.size(); i++) {
            MemoryEntry entry = relevantMemories.get(i);
            String entryText = String.format("[%s] %s\n", 
                    entry.getType().name(),
                    entry.getContent());
            
            // 估算 token 数（简单按字符数/4计算）
            int entryTokens = entryText.length() / 4;
            if (currentTokens + entryTokens > maxTokens) {
                break;
            }
            
            sb.append(entryText);
            currentTokens += entryTokens;
        }
        
        sb.append("======================\n");
        return sb.toString();
    }

    /**
     * 获取短期记忆中的所有条目
     */
    public List<MemoryEntry> getConversationHistory() {
        return conversationMemory.getAllEntries();
    }

    /**
     * 记录 LLM token 使用量
     */
    public void recordTokenUsage(int inputTokens, int outputTokens) {
        tokenBudget.recordUsage(inputTokens, outputTokens);
    }

    /**
     * 检查是否需要压缩并自动执行（内部方法）
     */
    private void compressIfNeeded() {
        if (tokenBudget.needsCompression(conversationMemory)) {
            String summary = contextCompressor.compress(conversationMemory);
            if (summary != null) {
                System.out.println("️ 已触发上下文压缩，摘要: " + summary);
            }
        }
    }

    /**
     * 手动触发压缩（公开方法，供外部调用）
     */
    public boolean checkAndCompress() {
        if (tokenBudget.needsCompression(conversationMemory)) {
            String summary = contextCompressor.compress(conversationMemory);
            if (summary != null) {
                System.out.println("🗜️ 已触发上下文压缩，摘要: " + summary);
                return true;
            }
        }
        return false;
    }

    /**
     * 从当前对话中提取关键事实到长期记忆
     * 通常在对话结束时调用（如 /clear 命令或程序退出前）
     */
    public List<String> extractAndStoreFacts() {
        List<MemoryEntry> entries = conversationMemory.getAllEntries();
        List<String> facts = contextCompressor.extractFacts(entries, longTermMemory);
        
        if (!facts.isEmpty()) {
            System.out.println("✅ 已提取 " + facts.size() + " 条事实到长期记忆");
        }
        
        return facts;
    }

    /**
     * 获取系统状态摘要（简洁版）
     */
    public String getSystemStatus() {
        StringBuilder sb = new StringBuilder();
        
        // Token 预算
        sb.append("Token 使用: ").append(conversationMemory.getCurrentTokens())
          .append("/").append(tokenBudget.getAvailableForConversation())
          .append(" (").append(String.format("%.1f%%", 
              conversationMemory.getCurrentTokens() * 100.0 / tokenBudget.getAvailableForConversation()))
          .append(")\n");
        
        // 短期记忆
        sb.append("短期记忆: ").append(conversationMemory.getAllEntries().size()).append(" 条\n");
        
        // 长期记忆
        sb.append("长期记忆: ").append(longTermMemory.getAllEntries().size()).append(" 条事实");
        
        return sb.toString();
    }

    /**
     * 显示完整的记忆状态报告（详细版）
     */
    public String getStatusReport() {
        StringBuilder sb = new StringBuilder();
        sb.append("========== 记忆状态报告 ==========\n\n");

        // Token 预算
        sb.append(" Token 预算:\n");
        sb.append("   上下文窗口: ").append(tokenBudget.getContextWindow()).append("\n");
        sb.append("   可用对话空间: ").append(tokenBudget.getAvailableForConversation()).append("\n");
        sb.append("   当前使用: ").append(conversationMemory.getCurrentTokens()).append("\n");
        sb.append("   使用率: ").append(String.format("%.1f%%", 
                conversationMemory.getCurrentTokens() * 100.0 / tokenBudget.getAvailableForConversation()))
                .append("\n\n");

        // 使用统计
        sb.append(" 使用统计:\n");
        sb.append("   LLM 调用次数: ").append(tokenBudget.getLlmCallCount()).append("\n");
        sb.append("   总输入 Token: ").append(tokenBudget.getTotalTokens()).append("\n\n");

        // 短期记忆
        sb.append("💬 短期记忆:\n");
        sb.append("   条目数量: ").append(conversationMemory.getAllEntries().size()).append("\n");
        List<MemoryEntry> recentEntries = conversationMemory.getAllEntries();
        if (!recentEntries.isEmpty()) {
            sb.append("   最新 3 条:\n");
            int start = Math.max(0, recentEntries.size() - 3);
            for (int i = start; i < recentEntries.size(); i++) {
                MemoryEntry entry = recentEntries.get(i);
                String preview = entry.getContent().length() > 50
                        ? entry.getContent().substring(0, 50) + "..."
                        : entry.getContent();
                sb.append("     [").append(entry.getType()).append("] ").append(preview).append("\n");
            }
        }
        sb.append("\n");

        // 压缩摘要
        List<MemoryEntry> summaries = conversationMemory.getCompressedSummaries();
        if (!summaries.isEmpty()) {
            sb.append(" 压缩摘要:\n");
            sb.append("   已压缩条目数: ").append(summaries.size()).append("\n");
            sb.append("\n");
        }

        // 长期记忆
        sb.append(" 长期记忆:\n");
        sb.append("   事实数量: ").append(longTermMemory.getAllEntries().size()).append("\n");
        sb.append("   总 Token 数: ").append(longTermMemory.getTokenCount()).append("\n");
        List<MemoryEntry> facts = longTermMemory.getAllEntries();
        if (!facts.isEmpty()) {
            sb.append("   最新事实:\n");
            for (int i = facts.size() - 1; i >= Math.max(0, facts.size() - 3); i--) {
                MemoryEntry fact = facts.get(i);
                String preview = fact.getContent().length() > 50
                        ? fact.getContent().substring(0, 50) + "..."
                        : fact.getContent();
                sb.append("     ").append(preview).append("\n");
            }
        }
        sb.append("\n");

        sb.append("======================================");
        return sb.toString();
    }

    /**
     * 清空所有记忆
     */
    public void clearAll() {
        conversationMemory.clear();
        longTermMemory.clear();
        tokenBudget.reset();
    }

    /**
     * 获取 Token 预算管理器
     */
    public TokenBudget getTokenBudget() {
        return tokenBudget;
    }

    /**
     * 获取短期记忆
     */
    public ConversationMemory getConversationMemory() {
        return conversationMemory;
    }

    /**
     * 获取长期记忆
     */
    public LongTermMemory getLongTermMemory() {
        return longTermMemory;
    }
}
