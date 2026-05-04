package com.hebut.memory;

import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public class ConversationMemory implements Memory {
    private final LinkedHashMap<String, MemoryEntry> entries;
    private final int maxTokens;
    private final AtomicInteger currentTokens;
    private final List<MemoryEntry> compressedSummaries;

    public ConversationMemory(int maxTokens) {
        this.maxTokens = maxTokens;
        this.entries = new LinkedHashMap<>();
        this.currentTokens = new AtomicInteger(0);
        this.compressedSummaries = new ArrayList<>();
    }

    @Override
    public void store(MemoryEntry entry) {
        entries.put(entry.getId(), entry);
        currentTokens.addAndGet(entry.getTokenCount());

        // 超出预算时自动淘汰最旧的条目
        while (currentTokens.get() > maxTokens && entries.size() > 1) {
            evictOldest();
        }
    }

    @Override
    public List<MemoryEntry> retrieve(String query) {
        // 返回所有条目（短期记忆按时间顺序）
        return new ArrayList<>(entries.values());
    }

    @Override
    public double getUsageRatio() {
        if (maxTokens == 0) return 0.0;
        return (double) currentTokens.get() / maxTokens;
    }

    @Override
    public void clear() {
        entries.clear();
        compressedSummaries.clear();
        currentTokens.set(0);
    }

    /**
     * 淘汰最旧的条目并保存到压缩摘要中
     */
    private void evictOldest() {
        if (entries.isEmpty()) return;
        
        String oldestKey = entries.keySet().iterator().next();
        MemoryEntry oldest = entries.remove(oldestKey);
        currentTokens.addAndGet(-oldest.getTokenCount());
        
        // 保存被淘汰的消息到压缩摘要列表
        compressedSummaries.add(oldest);
    }

    /**
     * 获取压缩摘要列表
     */
    public List<MemoryEntry> getCompressedSummaries() {
        return new ArrayList<>(compressedSummaries);
    }

    /**
     * 获取所有记忆条目
     */
    public List<MemoryEntry> getAllEntries() {
        return new ArrayList<>(entries.values());
    }

    /**
     * 获取当前 token 使用量
     */
    public int getCurrentTokens() {
        return currentTokens.get();
    }

    /**
     * 获取最大 token 限制
     */
    public int getMaxTokens() {
        return maxTokens;
    }
}
