package com.hebut.memory;

import com.huaban.analysis.jieba.JiebaSegmenter;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 记忆检索器 - 基于关键词、时间衰减和来源加权的相关记忆检索
 */
public class MemoryRetriever {
    private final ConversationMemory conversationMemory;
    private final LongTermMemory longTermMemory;
    private final JiebaSegmenter segmenter;

    public MemoryRetriever(ConversationMemory conversationMemory, LongTermMemory longTermMemory) {
        this.conversationMemory = conversationMemory;
        this.longTermMemory = longTermMemory;
        this.segmenter = new JiebaSegmenter();
    }

    /**
     * 检索相关记忆（短期 + 长期），默认返回 10 条
     */
    public List<MemoryEntry> retrieve(String query) {
        return retrieve(query, 10);
    }

    /**
     * 检索相关记忆（短期 + 长期）
     * @param query 查询内容
     * @param limit 返回的最大条目数
     * @return 按相关度排序的记忆条目列表
     */
    public List<MemoryEntry> retrieve(String query, int limit) {
        List<ScoredEntry> scored = new ArrayList<>();

        // 从短期记忆中检索
        for (MemoryEntry entry : conversationMemory.getAllEntries()) {
            double score = computeRelevanceScore(entry, query, false);
            if (score > 0) {
                scored.add(new ScoredEntry(entry, score, false));
            }
        }

        // 从长期记忆中检索（权重 1.2，因为更精炼）
        for (MemoryEntry entry : longTermMemory.getAllEntries()) {
            double score = computeRelevanceScore(entry, query, true);
            if (score > 0) {
                scored.add(new ScoredEntry(entry, score, true));
            }
        }

        return scored.stream()
                .sorted(Comparator.comparingDouble(ScoredEntry::getScore).reversed())
                .limit(limit)
                .map(ScoredEntry::getEntry)
                .collect(Collectors.toList());
    }

    /**
     * 计算相关性得分（考虑关键词匹配、时间衰减、来源加权三个维度）
     * @param entry 记忆条目
     * @param query 查询内容
     * @param isLongTerm 是否为长期记忆
     * @return 相关性得分
     */
    public double computeRelevanceScore(MemoryEntry entry, String query, boolean isLongTerm) {
        Set<String> queryTokens = tokenize(query);
        if (queryTokens.isEmpty()) return 0;
        
        // 关键词匹配得分
        double keywordScore = computeKeywordScore(entry, queryTokens);
        
        // 时间衰减
        double timeDecay = computeTimeDecay(entry.getTimestamp());
        
        // 来源加权（长期记忆给 1.2 倍权重，因为更精炼）
        double sourceWeight = isLongTerm ? 1.2 : 1.0;
        
        // 综合得分：关键词匹配 * 时间衰减 * 来源加权
        return keywordScore * timeDecay * sourceWeight;
    }

    /**
     * 计算关键词匹配得分
     */
    private double computeKeywordScore(MemoryEntry entry, Set<String> queryTokens) {
        String content = entry.getContent().toLowerCase();
        Set<String> contentTokens = tokenize(content);
        
        // 计算交集
        long matchCount = queryTokens.stream()
                .filter(contentTokens::contains)
                .count();
        
        // 元数据匹配
        long metadataMatch = 0;
        if (entry.getMetadata() != null) {
            metadataMatch = entry.getMetadata().values().stream()
                    .filter(value -> queryTokens.stream()
                            .anyMatch(token -> value.toLowerCase().contains(token)))
                    .count();
        }
        
        double contentScore = (double) matchCount / queryTokens.size();
        double metadataScore = (double) metadataMatch / Math.max(queryTokens.size(), 1);
        
        return contentScore * 0.7 + metadataScore * 0.3;
    }

    /**
     * 计算时间衰减（线性衰减）
     * 24 小时内从 1.0 线性衰减到 0.5，三天前的旧事权重更低
     */
    private double computeTimeDecay(Instant timestamp) {
        Duration duration = Duration.between(timestamp, Instant.now());
        double hours = duration.toMinutes() / 60.0;
        
        // 线性衰减：24小时内从1.0降到0.5，之后继续衰减
        // 公式：decay = max(0.1, 1.0 - (hours / 48.0))
        // 24小时: 1.0 - 24/48 = 0.5
        // 48小时: 1.0 - 48/48 = 0.0 (最低0.1)
        double decay = 1.0 - (hours / 48.0);
        return Math.max(0.1, decay);  // 最低保持 0.1 的权重
    }

    /**
     * 分词
     */
    private Set<String> tokenize(String text) {
        Set<String> tokens = new LinkedHashSet<>();
        List<String> words = segmenter.sentenceProcess(
                text.toLowerCase(Locale.ROOT).trim());
        for (String word : words) {
            String trimmed = word.trim();
            if (trimmed.length() >= 2 && !isPunctuation(trimmed)) {
                tokens.add(trimmed);
            }
        }
        return tokens;
    }

    /**
     * 判断是否为标点符号
     */
    private boolean isPunctuation(String text) {
        return text.matches("^[\\p{Punct}\\s]+$");
    }

    /**
     * 内部类：带分数的记忆条目
     */
    private static class ScoredEntry {
        private final MemoryEntry entry;
        private final double score;
        private final boolean isLongTerm;

        public ScoredEntry(MemoryEntry entry, double score, boolean isLongTerm) {
            this.entry = entry;
            this.score = score;
            this.isLongTerm = isLongTerm;
        }

        public MemoryEntry getEntry() {
            return entry;
        }

        public double getScore() {
            return score;
        }
        
        public boolean isLongTerm() {
            return isLongTerm;
        }
    }
}
