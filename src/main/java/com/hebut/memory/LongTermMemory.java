package com.hebut.memory;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.huaban.analysis.jieba.JiebaSegmenter;

import java.io.*;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

public class LongTermMemory implements Memory {
    private static final String STORAGE_DIR = ".paicli/memory";
    private static final String STORAGE_FILE = "long_term_memory.json";

    private final Map<String, MemoryEntry> entries;
    private final AtomicInteger tokenCounter;
    private final ObjectMapper mapper;
    private final JiebaSegmenter segmenter;
    private final Path storagePath;

    public LongTermMemory() {
        this.entries = new ConcurrentHashMap<>();
        this.tokenCounter = new AtomicInteger(0);
        this.mapper = new ObjectMapper()
                .enable(SerializationFeature.INDENT_OUTPUT)
                .registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule());
        this.segmenter = new JiebaSegmenter();
        this.storagePath = resolveStoragePath();
        
        // 启动时从磁盘加载
        loadFromDisk();
    }

    @Override
    public void store(MemoryEntry entry) {
        // 去重检查：内容完全相同或高度相似则跳过
        if (isDuplicate(entry)) {
            System.out.println("⚠️ [去重] 跳过重复记忆: " + entry.getContent());
            return;
        }

        entries.put(entry.getId(), entry);
        tokenCounter.addAndGet(entry.getTokenCount());
        saveToDisk();  // 每次存完都持久化
    }

    /**
     * 检查是否为重复记忆
     * 策略：
     * 1. 内容完全相同 -> 重复
     * 2. 核心关键词重叠度 > 80% -> 重复
     */
    private boolean isDuplicate(MemoryEntry newEntry) {
        String newContent = newEntry.getContent();
        
        for (MemoryEntry existing : entries.values()) {
            String existingContent = existing.getContent();
            
            // 1. 完全相同
            if (existingContent.equals(newContent)) {
                return true;
            }
            
            // 2. 检查关键词重叠度
            if (isSemanticallySimilar(newContent, existingContent)) {
                return true;
            }
        }
        
        return false;
    }

    /**
     * 检查两个内容是否语义相似（基于关键词重叠）
     */
    private boolean isSemanticallySimilar(String content1, String content2) {
        Set<String> tokens1 = tokenize(content1);
        Set<String> tokens2 = tokenize(content2);
        
        if (tokens1.isEmpty() || tokens2.isEmpty()) {
            return false;
        }
        
        // 计算交集
        Set<String> intersection = new HashSet<>(tokens1);
        intersection.retainAll(tokens2);
        
        // 计算并集
        Set<String> union = new HashSet<>(tokens1);
        union.addAll(tokens2);
        
        if (union.isEmpty()) {
            return false;
        }
        
        // Jaccard 相似度
        double similarity = (double) intersection.size() / union.size();
        
        // 如果相似度 > 0.6，认为是重复
        return similarity > 0.6;
    }

    @Override
    public List<MemoryEntry> retrieve(String query) {
        return search(query, 10);
    }

    @Override
    public double getUsageRatio() {
        return entries.size() > 0 ? 1.0 : 0.0;  // 长期记忆无固定上限
    }

    @Override
    public void clear() {
        entries.clear();
        tokenCounter.set(0);
        saveToDisk();
    }

    /**
     * 搜索记忆条目
     */
    public List<MemoryEntry> search(String query, int limit) {
        Set<String> queryTokens = tokenize(query);
        return entries.values().stream()
                .filter(entry -> matches(entry.getContent(), queryTokens) ||
                        entry.getMetadata().values().stream()
                                .anyMatch(value -> matches(value, queryTokens)))
                .sorted((a, b) -> compareByRelevance(a, b, queryTokens))
                .limit(limit)
                .collect(Collectors.toList());
    }

    /**
     * 计算相关性得分
     */
    public double computeRelevanceScore(MemoryEntry entry, Set<String> queryTokens) {
        long matchCount = entry.getContent().chars()
                .mapToObj(c -> String.valueOf((char) c))
                .filter(word -> queryTokens.contains(word))
                .count();
        
        long metadataMatchCount = entry.getMetadata().values().stream()
                .filter(value -> matches(value, queryTokens))
                .count();
        
        double contentScore = (double) matchCount / Math.max(queryTokens.size(), 1);
        double metadataScore = (double) metadataMatchCount / Math.max(queryTokens.size(), 1);
        
        return contentScore * 0.7 + metadataScore * 0.3;
    }

    /**
     * 解析存储路径
     */
    private Path resolveStoragePath() {
        String customDir = System.getProperty("paicli.memory.dir");
        if (customDir == null || customDir.isEmpty()) {
            customDir = System.getenv("PAICLI_MEMORY_DIR");
        }
        
        String baseDir = customDir != null && !customDir.isEmpty() ? customDir : STORAGE_DIR;
        return Paths.get(baseDir, STORAGE_FILE);
    }

    /**
     * 保存到磁盘
     */
    private void saveToDisk() {
        try {
            System.out.println("💾 [DEBUG] 准备保存长期记忆到: " + storagePath.toAbsolutePath());
            Files.createDirectories(storagePath.getParent());
            Map<String, Object> data = new HashMap<>();
            data.put("entries", entries);
            data.put("totalTokens", tokenCounter.get());
            mapper.writeValue(storagePath.toFile(), data);
            System.out.println("✅ [DEBUG] 成功保存 " + entries.size() + " 条记忆到: " + storagePath.toAbsolutePath());
        } catch (IOException e) {
            System.err.println("❌ Failed to save long-term memory: " + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * 从磁盘加载
     */
    @SuppressWarnings("unchecked")
    private void loadFromDisk() {
        if (!Files.exists(storagePath)) return;
        
        try {
            Map<String, Object> data = mapper.readValue(storagePath.toFile(), Map.class);
            Map<String, Map<String, Object>> rawEntries = 
                    (Map<String, Map<String, Object>>) data.getOrDefault("entries", new HashMap<>());
            
            for (Map.Entry<String, Map<String, Object>> entry : rawEntries.entrySet()) {
                Map<String, Object> raw = entry.getValue();
                
                // 处理 timestamp，兼容数字和字符串两种格式
                Instant timestamp;
                Object tsObj = raw.get("timestamp");
                if (tsObj instanceof Number) {
                    // 如果是数字类型（时间戳秒数）
                    double epochSeconds = ((Number) tsObj).doubleValue();
                    timestamp = Instant.ofEpochSecond((long) epochSeconds, 
                        (long) ((epochSeconds - (long) epochSeconds) * 1_000_000_000));
                } else if (tsObj instanceof String) {
                    // 如果是字符串类型（ISO-8601格式）
                    timestamp = Instant.parse((String) tsObj);
                } else {
                    // 默认使用当前时间
                    timestamp = Instant.now();
                }
                
                // 处理 tokenCount，兼容 Integer 和 Double
                int tokenCount;
                Object tcObj = raw.get("tokenCount");
                if (tcObj instanceof Number) {
                    tokenCount = ((Number) tcObj).intValue();
                } else {
                    tokenCount = 0;
                }
                
                MemoryEntry memEntry = new MemoryEntry(
                        entry.getKey(),
                        (String) raw.get("content"),
                        MemoryEntry.MemoryType.valueOf((String) raw.get("type")),
                        timestamp,
                        (Map<String, String>) raw.get("metadata"),
                        tokenCount
                );
                entries.put(entry.getKey(), memEntry);
            }
            
            // 处理 totalTokens，兼容 Integer 和 Double
            Object totalTokensObj = data.getOrDefault("totalTokens", 0);
            if (totalTokensObj instanceof Number) {
                tokenCounter.set(((Number) totalTokensObj).intValue());
            } else {
                tokenCounter.set(0);
            }
        } catch (IOException e) {
            System.err.println("Failed to load long-term memory: " + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * 分词
     */
    private Set<String> tokenize(String query) {
        Set<String> tokens = new LinkedHashSet<>();
        List<String> words = segmenter.sentenceProcess(
                query.toLowerCase(Locale.ROOT).trim());
        for (String word : words) {
            String trimmed = word.trim();
            if (trimmed.length() >= 2 && !isPunctuation(trimmed)) {
                tokens.add(trimmed);
            }
        }
        return tokens;
    }

    /**
     * 匹配文本和分词
     */
    private boolean matches(String text, Set<String> tokens) {
        if (text == null || text.isEmpty()) return false;
        String lowerText = text.toLowerCase(Locale.ROOT);
        return tokens.stream().anyMatch(lowerText::contains);
    }

    /**
     * 比较相关性
     */
    private int compareByRelevance(MemoryEntry a, MemoryEntry b, Set<String> queryTokens) {
        double scoreA = computeRelevanceScore(a, queryTokens);
        double scoreB = computeRelevanceScore(b, queryTokens);
        return Double.compare(scoreB, scoreA);  // 降序
    }

    /**
     * 判断是否为标点符号
     */
    private boolean isPunctuation(String text) {
        return text.matches("^[\\p{Punct}\\s]+$");
    }

    /**
     * 获取所有记忆条目
     */
    public List<MemoryEntry> getAllEntries() {
        return new ArrayList<>(entries.values());
    }

    /**
     * 获取当前 token 计数
     */
    public int getTokenCount() {
        return tokenCounter.get();
    }
}
