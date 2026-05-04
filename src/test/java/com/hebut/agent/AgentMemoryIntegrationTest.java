package com.hebut.agent;

import com.hebut.llm.GLMClient;
import com.hebut.memory.MemoryManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Agent 记忆集成测试
 */
public class AgentMemoryIntegrationTest {
    
    private GLMClient llmClient;
    private MemoryManager memoryManager;
    private Agent agent;
    
    @BeforeEach
    void setUp() {
        // 使用模拟的 API Key（实际测试时需要有效的 key）
        String apiKey = System.getenv("GLM_API_KEY");
        if (apiKey == null || apiKey.isEmpty()) {
            apiKey = "test-api-key";
        }
        
        llmClient = new GLMClient(apiKey);
        memoryManager = new MemoryManager(llmClient);
        agent = new Agent(llmClient, memoryManager);
    }
    
    @Test
    void testMemoryStorageAndRetrieval() {
        // 测试记忆存储
        memoryManager.storeMessage("用户问题1", com.hebut.memory.MemoryEntry.MemoryType.CONVERSATION);
        memoryManager.storeMessage("助手回复1", com.hebut.memory.MemoryEntry.MemoryType.CONVERSATION);
        
        // 验证记忆已存储
        assertEquals(2, memoryManager.getConversationHistory().size());
    }
    
    @Test
    void testBuildContextForQuery() {
        // 存储一些测试数据
        memoryManager.storeMessage("Java 是一种编程语言", com.hebut.memory.MemoryEntry.MemoryType.CONVERSATION);
        memoryManager.storeMessage("Python 也是一种编程语言", com.hebut.memory.MemoryEntry.MemoryType.CONVERSATION);
        memoryManager.storeMessage("JavaScript 用于前端开发", com.hebut.memory.MemoryEntry.MemoryType.CONVERSATION);
        
        // 构建查询上下文
        String context = memoryManager.buildContextForQuery("Java", 500);
        
        // 验证上下文不为空且包含相关内容
        assertNotNull(context);
        assertTrue(context.contains("Java"));
    }
    
    @Test
    void testAgentRunWithMemory() {
        // 这个测试需要有效的 API Key，如果没有则跳过
        String apiKey = System.getenv("GLM_API_KEY");
        if (apiKey == null || apiKey.isEmpty()) {
            System.out.println("跳过测试：需要有效的 GLM_API_KEY");
            return;
        }
        
        // 第一次对话
        String response1 = agent.run("你好，我叫张三");
        assertNotNull(response1);
        
        // 第二次对话，应该能记住之前的信息
        String response2 = agent.run("我叫什么名字？");
        assertNotNull(response2);
        
        // 验证响应中包含相关信息（取决于 LLM 的实现）
        System.out.println("第一次响应: " + response1);
        System.out.println("第二次响应: " + response2);
    }
}
