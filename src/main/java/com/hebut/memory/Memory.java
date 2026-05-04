package com.hebut.memory;

import java.util.List;

/**
 * 记忆接口 - 所有记忆组件的基础接口
 */
public interface Memory {
    
    /**
     * 存储记忆条目
     * @param entry 要存储的记忆条目
     */
    void store(MemoryEntry entry);

    /**
     * 检索记忆
     * @param query 查询关键词
     * @return 匹配的记忆条目列表
     */
    List<MemoryEntry> retrieve(String query);

    /**
     * 获取当前使用率
     * @return 使用率 (0.0 - 1.0)
     */
    double getUsageRatio();

    /**
     * 清空所有记忆
     */
    void clear();
}
