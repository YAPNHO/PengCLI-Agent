# 记忆系统集成到 Agent 的说明

## 概述

本次改动将记忆组件（MemoryManager、MemoryRetriever 等）集成到 Agent 和 PlanExecuteAgent 中，实现了智能记忆检索和上下文注入功能。

## 核心改动

### 1. MemoryManager 新增方法

**文件**: `src/main/java/com/hebut/memory/MemoryManager.java`

新增 `buildContextForQuery` 方法：
```java
public String buildContextForQuery(String query, int maxTokens)
```

**功能**:
- 根据用户查询检索相关记忆
- 构建格式化的记忆上下文字符串
- 控制 token 使用量，避免超出限制
- 返回带有标记的记忆上下文文本

### 2. Agent.run 方法重构

**文件**: `src/main/java/com/hebut/agent/Agent.java`

按照新的流程重构了 `run` 方法：

```java
public String run(String userInput) {
    // 1. 存入短期记忆
    memoryManager.storeMessage(userInput, MemoryEntry.MemoryType.CONVERSATION);

    // 2. 检索相关长期记忆，注入到 system prompt
    String memoryContext = memoryManager.buildContextForQuery(userInput, 500);
    if (!memoryContext.isEmpty()) {
        updateSystemPromptWithMemory(memoryContext);
    }

    // 3. 添加用户输入到历史（保持原文，不污染 user message）
    conversationHistory.add(Message.user(userInput));

    // ... ReAct 循环 ...
}
```

**关键改进**:
- 用户输入先存入短期记忆
- 从长期记忆中检索相关上下文
- 将记忆上下文注入到 system prompt（而不是污染 user message）
- 保持用户消息的原始性

### 3. 新增 updateSystemPromptWithMemory 方法

**文件**: `src/main/java/com/hebut/agent/Agent.java`

```java
private void updateSystemPromptWithMemory(String memoryContext)
```

**功能**:
- 将记忆上下文注入到 system prompt（而非 user message）
- **关键设计**：避免 LLM 将记忆内容误认为用户指令
- 没有相关记忆时恢复原始 system prompt
- 有记忆时将记忆上下文追加到 system prompt 末尾

**重要说明**：
> 记忆上下文必须注入到 system prompt 而不是拼接到 user message 中。如果放在 user message 里，LLM 可能把记忆内容当成用户的指令来执行，导致行为混乱。放在 system prompt 中，模型会将其视为背景信息参考，不会与用户输入混淆。

### 4. PlanExecuteAgent 集成

**文件**: `src/main/java/com/hebut/agent/PlanExecuteAgent.java`

- PlanExecuteAgent 已经共享同一个 MemoryManager 实例
- 在构造函数中传递给内部的 Agent 实例
- 无需额外修改，自动享受记忆功能

## 工作流程

### Agent.run 流程
1. **用户输入** → Agent.run(userInput)
2. **存储短期记忆** → memoryManager.storeMessage(userInput, CONVERSATION)
3. **检索相关记忆** → memoryManager.buildContextForQuery()
4. **注入 system prompt** → updateSystemPromptWithMemory()
5. **添加用户消息** → conversationHistory.add(Message.user(userInput))
6. **正常 ReAct 循环** → LLM 调用、工具执行等
7. **存储工具结果** → memoryManager.storeMessage(result, TOOL_RESULT)
8. **存储助手回复** → memoryManager.storeMessage(response, CONVERSATION)
9. **记录 Token 使用** → memoryManager.recordTokenUsage(inputTokens, outputTokens)

### PlanExecuteAgent 增强流程
1. **任务执行时** → 检索相关长期记忆，注入到 task system prompt
2. **计划完成后** → 自动提取关键事实到长期记忆（无需等待 /clear）
3. **清空历史时** → 先提取事实，再清空短期记忆

### CLI 命令
- `/memory` - 查看记忆系统完整状态
- `/save 事实内容` - 手动保存关键事实到长期记忆
- `clear` - 清空对话历史（自动提取事实到长期记忆）

## 优势

1. **不污染用户消息**: 记忆上下文注入到 system prompt，保持 user message 的纯净
2. **智能检索**: 基于关键词匹配、时间衰减、来源加权的综合评分算法
3. **Token 控制**: 严格控制记忆上下文的 token 使用量
4. **透明集成**: PlanExecuteAgent 自动继承记忆功能，无需额外配置
5. **完整记录**: 工具执行结果、助手回复、Token 使用量全部同步存入记忆系统
6. **智能清空**: `/clear` 命令先提取关键事实到长期记忆，再清空短期记忆
7. **自动提取**: PlanExecuteAgent 计划执行完成后自动提取事实，无需手动操作
8. **任务增强**: 执行每个 Task 时注入长期记忆上下文，LLM 可参考历史项目信息
9. **手动保存**: `/save` 命令支持用户手动保存关键事实到长期记忆

## 测试

创建了集成测试类 `AgentMemoryIntegrationTest.java`，包含：
- 记忆存储和检索测试
- 上下文构建测试
- Agent 运行时的记忆功能测试

## 注意事项

1. 记忆上下文的最大 token 数设置为 500，可根据需要调整
2. System prompt 会在每次有相关记忆时被更新
3. 长期记忆的权重是短期记忆的 1.2 倍（更精炼）
4. 时间衰减采用线性衰减，48 小时后降到最低权重 0.1

## 增强功能详解

### 1. 智能清空历史 (`clear` 命令)

**传统方式**：直接清空所有对话历史，丢失重要信息

**优化后**：
```java
public void clearHistory() {
    // 先提取关键事实到长期记忆
    memoryManager.extractAndStoreFacts();
    
    // 再清空短期记忆和对话历史
    conversationHistory.clear();
    conversationHistory.add(Message.system(SYSTEM_PROMPT));
    memoryManager.getConversationMemory().clear();
}
```

**关键特性**：
- **自动提取**：`extractAndStoreFacts()` 会自动从当前对话中提取关键事实
- **零操作**：用户只需输入 `/clear`，全程不需要任何额外操作
- **智能识别**：自动识别用户偏好、项目配置、重要决策等关键信息
- **永久保存**：提取的事实存入长期记忆，即使清空短期记忆也不会丢失

**优势**：
- 自动从对话中提取用户偏好、项目配置、重要决策等关键事实
- 保存到长期记忆，下次对话时可以检索使用
- 短期记忆清空，释放 Token 空间

### 2. PlanExecuteAgent 任务级记忆注入

**执行每个 Task 时**：
```java
// 检索相关长期记忆，注入到任务上下文
String memoryContext = memoryManager.buildContextForQuery(task.getDescription(), 300);

if (!memoryContext.isEmpty()) {
    messages.add(Message.system(EXECUTION_PROMPT + "\n" + memoryContext));
} else {
    messages.add(Message.system(EXECUTION_PROMPT));
}
```

**优势**：
- LLM 可以参考之前的项目信息做决策
- 例如：之前提到过使用 Java 17，新任务会自动参考这个信息
- 提高任务执行的准确性和一致性

### 3. 计划完成后自动提取事实

**流程**：
```java
ExecutionPlan result = executeWithReplan(plan);

// 计划执行完成后，自动提取关键事实到长期记忆
memoryManager.extractAndStoreFacts();
```

**优势**：
- 无需等待用户手动 `/clear`
- 及时保存重要信息，避免丢失
- 适合长时间运行的复杂任务

### 4. CLI 新增命令

#### `/memory` - 查看记忆状态
显示完整的记忆系统状态报告：
- Token 预算和使用情况
- 短期记忆条目
- 压缩摘要
- 长期记忆事实

#### `/save 事实内容` - 手动保存事实
```bash
/save 用户偏好使用 Java 17 和 Maven 构建工具
```

**优势**：
- 用户可以主动保存重要信息
- 标记为 `source: manual`，便于追踪来源
- 同时保存到 Agent 和 PlanExecuteAgent 的记忆系统

### 5. 事实提取机制

**提取类型**：
1. **用户偏好**：技术偏好、工具偏好等
2. **项目配置**：技术栈、项目结构等
3. **重要决策**：架构选择、关键实现等

**格式**：
```
[PREFERENCE] 用户偏好使用 Java 17
[CONFIG] 项目使用 Maven 构建工具
[DECISION] 采用微服务架构
```
