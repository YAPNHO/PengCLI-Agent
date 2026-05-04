package com.hebut.memory;

/**
 * Token 预算管理器 - 分配和监控 token 使用量
 */
public class TokenBudget {
    private final int contextWindow;       // 模型上下文窗口大小
    private final int reservedForSystem;   // 系统提示词预留
    private final int reservedForTools;    // 工具定义预留
    private final int reservedForResponse; // 模型响应预留

    private int totalInputTokens;
    private int totalOutputTokens;
    private int llmCallCount;

    public TokenBudget() {
        this(200000, 500, 800, 2000);  // GLM-4.7 默认配置
    }

    public TokenBudget(int contextWindow, int reservedForSystem, 
                      int reservedForTools, int reservedForResponse) {
        this.contextWindow = contextWindow;
        this.reservedForSystem = reservedForSystem;
        this.reservedForTools = reservedForTools;
        this.reservedForResponse = reservedForResponse;
        this.totalInputTokens = 0;
        this.totalOutputTokens = 0;
        this.llmCallCount = 0;
    }

    /**
     * 获取可用于对话历史的 token 数量
     */
    public int getAvailableForConversation() {
        return contextWindow - reservedForSystem
             - reservedForTools - reservedForResponse;
    }

    /**
     * 判断是否需要压缩
     * @param memory 对话记忆
     * @return 是否超过 80% 预算
     */
    public boolean needsCompression(ConversationMemory memory) {
        return memory.getCurrentTokens() > getAvailableForConversation() * 0.8;
    }

    /**
     * 记录 LLM 调用消耗
     */
    public void recordUsage(int inputTokens, int outputTokens) {
        totalInputTokens += inputTokens;
        totalOutputTokens += outputTokens;
        llmCallCount++;
    }

    /**
     * 获取使用情况报告
     */
    public String getUsageReport() {
        return String.format(
            "Token 统计: 调用 %d 次 | 总输入: %d | 总输出: %d",
            llmCallCount, totalInputTokens, totalOutputTokens);
    }

    /**
     * 获取总 token 使用量
     */
    public int getTotalTokens() {
        return totalInputTokens + totalOutputTokens;
    }

    /**
     * 获取 LLM 调用次数
     */
    public int getLlmCallCount() {
        return llmCallCount;
    }

    /**
     * 获取上下文窗口大小
     */
    public int getContextWindow() {
        return contextWindow;
    }

    /**
     * 获取系统提示词预留
     */
    public int getReservedForSystem() {
        return reservedForSystem;
    }

    /**
     * 获取工具定义预留
     */
    public int getReservedForTools() {
        return reservedForTools;
    }

    /**
     * 获取响应预留
     */
    public int getReservedForResponse() {
        return reservedForResponse;
    }

    /**
     * 重置统计
     */
    public void reset() {
        totalInputTokens = 0;
        totalOutputTokens = 0;
        llmCallCount = 0;
    }

    @Override
    public String toString() {
        return String.format(
            "TokenBudget{window=%d, available=%d, used=%d, calls=%d}",
            contextWindow, getAvailableForConversation(), getTotalTokens(), llmCallCount
        );
    }
}
