package com.hebut.memory;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public class MemoryEntry {
    private final String id;
    private final String content;
    private final MemoryType type;
    private final Instant timestamp;
    private final Map<String, String> metadata;
    private final int tokenCount;

    public enum MemoryType {
        CONVERSATION,  // 对话记忆
        FACT,          // 事实记忆（用户偏好、项目信息）
        SUMMARY,       // 摘要记忆
        TOOL_RESULT    // 工具执行结果
    }

    public MemoryEntry(String content, MemoryType type) {
        this(content, type, null);
    }

    public MemoryEntry(String content, MemoryType type, Map<String, String> metadata) {
        this.id = UUID.randomUUID().toString();
        this.content = content;
        this.type = type;
        this.timestamp = Instant.now();
        this.metadata = metadata;
        this.tokenCount = estimateTokens(content);
    }

    public MemoryEntry(String id, String content, MemoryType type, Instant timestamp, 
                      Map<String, String> metadata, int tokenCount) {
        this.id = id;
        this.content = content;
        this.type = type;
        this.timestamp = timestamp;
        this.metadata = metadata;
        this.tokenCount = tokenCount;
    }

    public String getId() {
        return id;
    }

    public String getContent() {
        return content;
    }

    public MemoryType getType() {
        return type;
    }

    public Instant getTimestamp() {
        return timestamp;
    }

    public Map<String, String> getMetadata() {
        return metadata;
    }

    public int getTokenCount() {
        return tokenCount;
    }

    /**
     * 估算文本的 token 数量
     * 中文约 1.5 字一个 token，英文约 4 个字符一个 token
     * @param text 要估算的文本
     * @return token 数量
     */
    public static int estimateTokens(String text) {
        if (text == null || text.isEmpty()) return 0;
        long chineseChars = text.chars()
            .filter(c -> c > 0x4E00 && c < 0x9FFF).count();
        long otherChars = text.length() - chineseChars;
        return (int) Math.ceil(chineseChars / 1.5 + otherChars / 4.0);
    }

    @Override
    public String toString() {
        return "MemoryEntry{" +
                "id='" + id + '\'' +
                ", content='" + content + '\'' +
                ", type=" + type +
                ", timestamp=" + timestamp +
                ", metadata=" + metadata +
                ", tokenCount=" + tokenCount +
                '}';
    }
}
