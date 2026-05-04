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
        // 去重检查：内容完全相同则跳过
        boolean exists = entries.values().stream()
                .anyMatch(e -> e.getContent().equals(entry.getContent()));
        if (exists) return;

        entries.put(entry.getId(), entry);
        tokenCounter.addAndGet(entry.getTokenCount());
        saveToDisk();  // 每次存完都持久化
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
            Files.createDirectories(storagePath.getParent());
            Map<String, Object> data = new HashMap<>();
            data.put("entries", entries);
            data.put("totalTokens", tokenCounter.get());
            mapper.writeValue(storagePath.toFile(), data);
        } catch (IOException e) {
            System.err.println("Failed to save long-term memory: " + e.getMessage());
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
                MemoryEntry memEntry = new MemoryEntry(
                        entry.getKey(),
                        (String) raw.get("content"),
                        MemoryEntry.MemoryType.valueOf((String) raw.get("type")),
                        Instant.parse((String) raw.get("timestamp")),
                        (Map<String, String>) raw.get("metadata"),
                        (Integer) raw.get("tokenCount")
                );
                entries.put(entry.getKey(), memEntry);
            }
            
            tokenCounter.set((Integer) data.getOrDefault("totalTokens", 0));
        } catch (IOException e) {
            System.err.println("Failed to load long-term memory: " + e.getMessage());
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
