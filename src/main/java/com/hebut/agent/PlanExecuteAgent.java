package com.hebut.agent;

import com.hebut.llm.ChatResponse;
import com.hebut.llm.GLMClient;
import com.hebut.llm.Message;
import com.hebut.llm.ToolCall;
import com.hebut.memory.MemoryEntry;
import com.hebut.memory.MemoryManager;
import com.hebut.plan.ExecutionPlan;
import com.hebut.plan.Planner;
import com.hebut.plan.Task;
import com.hebut.tool.ToolRegistry;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public class PlanExecuteAgent {
    private static final String EXECUTION_PROMPT = """
            你是一个任务执行专家。你需要执行指定的任务，并返回执行结果。
            
            你可以使用以下工具来完成任务：
            1. read_file - 读取文件内容
            2. write_file - 写入文件内容
            3. execute_command - 执行Shell命令
            
            请根据任务描述选择合适的工具执行，执行完成后用简洁的语言总结结果。
            请用中文回复。
            """;

    private static final int MAX_REPLAN_ATTEMPTS = 2;
    private static final int MAX_TOOL_ITERATIONS = 5;
    private static final String[] ACTION_KEYWORDS = {"创建", "写", "读", "执行", "然后", "接着"};

    private final GLMClient llmClient;
    private final ToolRegistry toolRegistry;
    private final Planner planner;
    private final Agent reactAgent;
    private final MemoryManager memoryManager;

    public PlanExecuteAgent(GLMClient llmClient) {
        this(llmClient, null);
    }

    public PlanExecuteAgent(GLMClient llmClient, MemoryManager memoryManager) {
        this.llmClient = llmClient;
        this.toolRegistry = new ToolRegistry();
        this.planner = new Planner(llmClient);
        this.memoryManager = memoryManager != null ? memoryManager : new MemoryManager(llmClient);
        this.reactAgent = new Agent(llmClient, this.memoryManager);
    }

    public PlanExecuteAgent(String apiKey) {
        this(new GLMClient(apiKey));
    }

    public String run(String userInput) {
        // 1. 存入短期记忆（自动检查压缩）
        memoryManager.addUserMessage(userInput);
        
        // 2. 检索相关长期记忆，注入到 system prompt（对于 PlanExecuteAgent，这里不需要显式注入）
        // 因为 PlanExecuteAgent 内部会创建新的 Agent 实例，它们会共享 memoryManager
        
        if (shouldPlan(userInput)) {
            System.out.println(" 检测到复杂任务，使用 Plan-and-Execute 模式");
            return runWithPlan(userInput);
        } else {
            System.out.println("⚡ 检测到简单任务，使用 ReAct 模式");
            return runWithReAct(userInput);
        }
    }

    private boolean shouldPlan(String input) {
        int actionCount = 0;
        for (String keyword : ACTION_KEYWORDS) {
            if (input.contains(keyword)) actionCount++;
        }
        return actionCount >= 3 || input.length() > 50;
    }

    private String runWithReAct(String userInput) {
        if (reactAgent != null) {
            return reactAgent.run(userInput);
        }
        return runWithPlan(userInput);
    }

    private String runWithPlan(String userInput) {
        try {
            System.out.println(" 正在制定执行计划...");
            ExecutionPlan plan = planner.createPlan(userInput);
            plan.printStatus();
            ExecutionPlan result = executeWithReplan(plan);
            
            // 计划执行完成后，自动提取关键事实到长期记忆
            memoryManager.extractAndStoreFacts();
            
            return buildResult(result);
        } catch (IOException e) {
            return "❌ 规划失败: " + e.getMessage();
        }
    }

    private ExecutionPlan executeWithReplan(ExecutionPlan plan) throws IOException {
        int replanAttempts = 0;

        while (replanAttempts <= MAX_REPLAN_ATTEMPTS) {
            plan.markStarted();

            for (String taskId : plan.getExecutionOrder()) {
                Task task = plan.getTask(taskId);
                if (task == null) continue;

                if (task.getStatus() == Task.TaskStatus.COMPLETED ||
                    task.getStatus() == Task.TaskStatus.SKIPPED) {
                    continue;
                }

                boolean success = executeTask(task, plan);
                plan.printStatus();

                if (!success) {
                    if (replanAttempts < MAX_REPLAN_ATTEMPTS) {
                        System.out.println("⚠️ 任务执行失败，尝试重新规划...");
                        replanAttempts++;
                        plan = planner.replan(plan, task.getError());
                        plan.printStatus();
                        break;
                    } else {
                        plan.fail("任务 " + task.getId() + " 失败: " + task.getError());
                        return plan;
                    }
                }
            }

            if (plan.allTasksCompleted()) {
                plan.markCompleted();
                return plan;
            }
        }

        plan.fail("超过最大重新规划次数");
        return plan;
    }

    private boolean executeTask(Task task, ExecutionPlan plan) {
        task.markStarted();
        System.out.println("▶️ 执行任务: " + task.getDescription());

        try {
            // 检索相关长期记忆，注入到任务上下文
            String memoryContext = memoryManager.buildContextForQuery(task.getDescription(), 300);
            String context = buildTaskContext(task, plan);
            
            List<Message> messages = new ArrayList<>();
            // 如果有相关记忆，追加到 system prompt
            if (!memoryContext.isEmpty()) {
                messages.add(Message.system(EXECUTION_PROMPT + "\n" + memoryContext));
            } else {
                messages.add(Message.system(EXECUTION_PROMPT));
            }
            messages.add(Message.user(context));

            int iteration = 0;
            int totalPromptTokens = 0;
            int totalCompletionTokens = 0;
            
            while (iteration < MAX_TOOL_ITERATIONS) {
                iteration++;
                System.out.print(" 思考中...");
                
                ChatResponse response = llmClient.chat(messages, toolRegistry.getToolDefinitions());
                System.out.println("\r\r");
                
                if (response.usage() != null) {
                    totalPromptTokens += response.usage().promptTokens();
                    totalCompletionTokens += response.usage().completionTokens();
                    memoryManager.recordTokenUsage(
                            response.usage().promptTokens(),
                            response.usage().completionTokens());
                }

                if (response.hasToolCalls()) {
                    messages.add(Message.assistant(response.content(), response.toolCalls()));

                    for (ToolCall toolCall : response.toolCalls()) {
                        System.out.println(" 调用工具: " + toolCall.function().name());
                        System.out.println("   参数: " + toolCall.function().arguments());
                        
                        String result = toolRegistry.executeTool(
                                toolCall.function().name(),
                                toolCall.function().arguments()
                        );
                        // 记录工具结果到对话历史
                        messages.add(Message.tool(result, toolCall.id()));
                        // 存储工具结果到记忆系统（自动检查压缩）
                        memoryManager.addToolResult(toolCall.function().name(), result);
                    }
                    continue;
                } else {
                    task.markCompleted(response.content());
                    System.out.println("✅ 任务完成: " + task.getDescription());
                    
                    // 存储助手回复到记忆系统（自动检查压缩）
                    memoryManager.addAssistantMessage(
                            "任务: " + task.getDescription() + "\n结果: " + response.content());
                    
                    // 记录 Token 使用量
                    memoryManager.recordTokenUsage(totalPromptTokens, totalCompletionTokens);
                    
                    System.out.println(" Token使用总量：输入=" + totalPromptTokens +
                            ", 输出=" + totalCompletionTokens);
                    return true;
                }
            }

            task.markFailed("执行超过最大迭代次数");
            System.out.println("❌ 任务失败: " + task.getDescription());
            return false;

        } catch (IOException e) {
            task.markFailed(e.getMessage());
            System.out.println(" 任务失败: " + task.getDescription() + " - " + e.getMessage());
            return false;
        }
    }

    private String buildTaskContext(Task task, ExecutionPlan plan) {
        StringBuilder sb = new StringBuilder();
        sb.append("请执行以下任务：\n\n");
        sb.append("任务ID: ").append(task.getId()).append("\n");
        sb.append("任务描述: ").append(task.getDescription()).append("\n");
        sb.append("任务类型: ").append(task.getType()).append("\n\n");

        if (!task.getDependencies().isEmpty()) {
            sb.append("前置任务结果：\n");
            for (String depId : task.getDependencies()) {
                Task dep = plan.getTask(depId);
                if (dep != null && dep.getResult() != null) {
                    sb.append("- ").append(dep.getDescription()).append(":\n");
                    sb.append("  ").append(dep.getResult()).append("\n");
                }
            }
            sb.append("\n");
        }

        sb.append("请执行该任务并返回结果。");
        return sb.toString();
    }

    private String buildResult(ExecutionPlan plan) {
        StringBuilder sb = new StringBuilder();
        sb.append("========== 执行结果 ==========\n");
        sb.append("目标: ").append(plan.getGoal()).append("\n");
        sb.append("状态: ").append(plan.getStatus()).append("\n");
        sb.append("耗时: ").append(plan.getDuration()).append("ms\n\n");

        sb.append("任务执行详情：\n");
        for (String taskId : plan.getExecutionOrder()) {
            Task task = plan.getTask(taskId);
            if (task != null) {
                String icon = getStatusIcon(task.getStatus());
                sb.append(String.format("%s %s [%s]", icon, task.getDescription(), task.getStatus()));
                if (task.getResult() != null) {
                    sb.append("\n   结果: ").append(task.getResult());
                }
                if (task.getError() != null) {
                    sb.append("\n   错误: ").append(task.getError());
                }
                sb.append("\n");
            }
        }

        if (plan.getSummary() != null) {
            sb.append("\n总结: ").append(plan.getSummary());
        }

        sb.append("\n==============================");
        return sb.toString();
    }

    private String getStatusIcon(Task.TaskStatus status) {
        switch (status) {
            case PENDING: return "️";
            case RUNNING: return "▶️";
            case COMPLETED: return "✅";
            case FAILED: return "❌";
            case SKIPPED: return "⏭️";
            default: return "❓";
        }
    }

    /**
     * 清空对话历史并提取事实到长期记忆
     */
    public void clearHistory() {
        // 先提取关键事实到长期记忆
        memoryManager.extractAndStoreFacts();
        
        // 清空内部 Agent 的历史
        if (reactAgent != null) {
            reactAgent.clearHistory();
        }
        
        // 清空短期记忆
        memoryManager.getConversationMemory().clear();
    }

    /**
     * 清空对话历史（不提取事实，用于外部已提取的情况）
     */
    public void clearHistoryWithoutExtract() {
        // 只清空内部 Agent 的历史和短期记忆
        if (reactAgent != null) {
            reactAgent.clearHistoryWithoutExtract();
        }
        
        // 清空短期记忆
        memoryManager.getConversationMemory().clear();
    }

    /**
     * 手动保存事实到长期记忆
     */
    public void saveFact(String fact) {
        memoryManager.getLongTermMemory().store(
            new MemoryEntry(fact, MemoryEntry.MemoryType.FACT, 
                java.util.Map.of("source", "manual"))
        );
        System.out.println("✅ 已保存事实到长期记忆: " + fact);
    }
}
