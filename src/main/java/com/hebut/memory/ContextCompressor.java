package com.hebut.memory;

import com.hebut.llm.ChatResponse;
import com.hebut.llm.GLMClient;
import com.hebut.llm.Message;

import java.io.IOException;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 上下文压缩器 - 使用 Map-Reduce 策略压缩对话历史
 */
public class ContextCompressor {
    private static final String SUMMARY_PROMPT = """
            请将以下对话内容压缩成一段简洁的摘要。
            保留关键信息、重要决策和用户偏好，去除冗余内容。
            摘要应该是一句话或一段简短的文字。
            
            对话内容：
            %s
            """;

    private static final String REDUCE_PROMPT = """
            请将以下多个对话摘要合并成一个综合摘要。
            保留所有关键信息，去除重复内容，确保逻辑连贯。
            
            摘要列表：
            %s
            """;

    private static final String EXTRACT_FACTS_PROMPT = """
            请从以下对话中提取关键事实信息，包括：
            1. 用户偏好（技术偏好、工具偏好等）
            2. 项目配置（技术栈、项目结构等）
            3. 重要决策（架构选择、关键实现等）
            
            每行一条事实，格式：[类型] 事实描述
            
            对话内容：
            %s
            """;

    private final GLMClient llmClient;
    private final int chunkSize;
    private final int retainRecentRounds;

    public ContextCompressor(GLMClient llmClient) {
        this(llmClient, 5, 3);
    }

    public ContextCompressor(GLMClient llmClient, int chunkSize, int retainRecentRounds) {
        this.llmClient = llmClient;
        this.chunkSize = chunkSize;
        this.retainRecentRounds = retainRecentRounds;
    }

    /**
     * 压缩对话历史
     * @param memory 对话记忆
     * @return 压缩后的摘要
     */
    public String compress(ConversationMemory memory) {
        List<MemoryEntry> allEntries = memory.getAllEntries();
        if (allEntries.size() <= retainRecentRounds) {
            return null;  // 无需压缩
        }

        // 分割：旧消息 vs 近期消息（必须拷贝，因为后面会 clear 底层集合）
        int splitPoint = allEntries.size() - retainRecentRounds;
        List<MemoryEntry> oldEntries = new ArrayList<>(allEntries.subList(0, splitPoint));
        List<MemoryEntry> recentEntries = new ArrayList<>(allEntries.subList(splitPoint, allEntries.size()));

        // Map 阶段
        List<String> chunkSummaries = mapPhase(oldEntries);

        if (chunkSummaries.isEmpty()) {
            return null;
        }

        // Reduce 阶段
        String finalSummary = chunkSummaries.size() == 1
                ? chunkSummaries.get(0)
                : reducePhase(chunkSummaries);

        // 清空旧记忆，注入摘要，保留近期记忆
        memory.clear();
        memory.store(new MemoryEntry(
                "[历史对话摘要] " + finalSummary,
                MemoryEntry.MemoryType.SUMMARY
        ));
        for (MemoryEntry entry : recentEntries) {
            memory.store(entry);
        }

        return finalSummary;
    }

    /**
     * 从对话中提取事实到长期记忆
     */
    public List<String> extractFacts(List<MemoryEntry> entries, LongTermMemory longTermMemory) {
        if (entries.isEmpty()) {
            System.out.println("⚠️ 没有对话内容可提取事实");
            return Collections.emptyList();
        }

        System.out.println("📝 开始从 " + entries.size() + " 条对话中提取事实...");

        String conversation = entries.stream()
                .map(e -> String.format("[%s] %s", e.getType(), e.getContent()))
                .collect(Collectors.joining("\n"));

        String prompt = String.format(EXTRACT_FACTS_PROMPT, conversation);
        List<Message> messages = List.of(Message.user(prompt));

        try {
            ChatResponse response = llmClient.chat(messages, List.of());
            if (response.content() == null || response.content().isEmpty()) {
                System.out.println("⚠️ LLM 返回空内容，未提取到事实");
                return Collections.emptyList();
            }

            System.out.println("🤖 LLM 提取的原始内容:\n" + response.content());

            List<String> facts = Arrays.stream(response.content().split("\n"))
                    .map(String::trim)
                    .filter(line -> !line.isEmpty())
                    .filter(line -> line.startsWith("[") && line.contains("]")) // 只保留符合格式的事实
                    .collect(Collectors.toList());

            if (facts.isEmpty()) {
                System.out.println("⚠️ LLM 返回内容但不符合事实格式，未提取到事实");
                return Collections.emptyList();
            }

            // 逐条存入长期记忆
            System.out.println("💾 正在保存 " + facts.size() + " 条事实到长期记忆...");
            for (String fact : facts) {
                longTermMemory.store(new MemoryEntry(
                        fact,
                        MemoryEntry.MemoryType.FACT,
                        Map.of("extracted_from", "conversation")
                ));
            }
            System.out.println("✅ 成功保存 " + facts.size() + " 条事实到长期记忆文件: long_term_memory.json");

            return facts;
        } catch (IOException e) {
            System.err.println("❌ Failed to extract facts: " + e.getMessage());
            return Collections.emptyList();
        }
    }

    /**
     * Map 阶段：将旧消息分块并生成摘要
     */
    private List<String> mapPhase(List<MemoryEntry> entries) {
        List<String> summaries = new ArrayList<>();
        
        for (int i = 0; i < entries.size(); i += chunkSize) {
            List<MemoryEntry> chunk = entries.subList(i, Math.min(i + chunkSize, entries.size()));
            String chunkContent = chunk.stream()
                    .map(e -> String.format("[%s] %s", e.getType(), e.getContent()))
                    .collect(Collectors.joining("\n"));

            String prompt = String.format(SUMMARY_PROMPT, chunkContent);
            List<Message> messages = List.of(Message.user(prompt));

            try {
                ChatResponse response = llmClient.chat(messages, List.of());
                if (response.content() != null && !response.content().isEmpty()) {
                    summaries.add(response.content());
                }
            } catch (IOException e) {
                System.err.println("Failed to compress chunk: " + e.getMessage());
            }
        }

        return summaries;
    }

    /**
     * Reduce 阶段：合并多个分片摘要
     */
    private String reducePhase(List<String> chunkSummaries) {
        if (chunkSummaries.isEmpty()) return "";
        if (chunkSummaries.size() == 1) return chunkSummaries.get(0);

        String summariesText = chunkSummaries.stream()
                .map(s -> "- " + s)
                .collect(Collectors.joining("\n"));

        String prompt = String.format(REDUCE_PROMPT, summariesText);
        List<Message> messages = List.of(Message.user(prompt));

        try {
            ChatResponse response = llmClient.chat(messages, List.of());
            return response.content() != null ? response.content() : summariesText;
        } catch (IOException e) {
            System.err.println("Failed to reduce summaries: " + e.getMessage());
            return String.join("\n", chunkSummaries);
        }
    }

    /**
     * 获取每块大小
     */
    public int getChunkSize() {
        return chunkSize;
    }

    /**
     * 获取保留的近期轮数
     */
    public int getRetainRecentRounds() {
        return retainRecentRounds;
    }
}
