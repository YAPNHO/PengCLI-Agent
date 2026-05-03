package com.hebut.agent;

import com.hebut.llm.ChatResponse;
import com.hebut.llm.GLMClient;
import com.hebut.llm.Message;
import com.hebut.llm.ToolCall;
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
    private final Agent reactAgent;  // ReAct 模式的 Agent

    public PlanExecuteAgent(String apiKey) {
        this.llmClient = new GLMClient(apiKey);
        this.toolRegistry = new ToolRegistry();
        this.planner = new Planner(llmClient);
        this.reactAgent = new Agent(apiKey);
    }

    public PlanExecuteAgent(GLMClient llmClient, ToolRegistry toolRegistry, Planner planner) {
        this.llmClient = llmClient;
        this.toolRegistry = toolRegistry;
        this.planner = planner;
        this.reactAgent = null;  // 外部构造时不提供 ReAct Agent
    }

    public String run(String userInput) {
        // 启发式判断：简单任务用 ReAct，复杂任务用 Plan-and-Execute
        if (shouldPlan(userInput)) {
            System.out.println("🧠 检测到复杂任务，使用 Plan-and-Execute 模式");
            return runWithPlan(userInput);
        } else {
            System.out.println("⚡ 检测到简单任务，使用 ReAct 模式");
            return runWithReAct(userInput);
        }
    }

    // 启发式判断是否需要规划
    private boolean shouldPlan(String input) {
        // 包含多个动作关键词或长度超过50字符，需要规划
        int actionCount = 0;
        for (String keyword : ACTION_KEYWORDS) {
            if (input.contains(keyword)) actionCount++;
        }
        return actionCount >= 3 || input.length() > 50;
    }

    // ReAct 模式：简单任务直接执行
    private String runWithReAct(String userInput) {
        if (reactAgent != null) {
            return reactAgent.run(userInput);
        }
        // 降级到 Plan-and-Execute
        return runWithPlan(userInput);
    }

    // Plan-and-Execute 模式：复杂任务先规划再执行
    private String runWithPlan(String userInput) {
        try {
            // 1. 创建执行计划
            System.out.println("📋 正在制定执行计划...");
            ExecutionPlan plan = planner.createPlan(userInput);

            // 2. 显示计划
            plan.printStatus();

            // 3. 执行计划（支持重新规划）
            ExecutionPlan result = executeWithReplan(plan);

            // 4. 返回结果
            return buildResult(result);
        } catch (IOException e) {
            return "❌ 规划失败: " + e.getMessage();
        }
    }
    private ExecutionPlan executeWithReplan(ExecutionPlan plan) throws IOException {
        int replanAttempts = 0;

        while (replanAttempts <= MAX_REPLAN_ATTEMPTS) {
            plan.markStarted();

            // 按拓扑顺序执行每个任务
            for (String taskId : plan.getExecutionOrder()) {
                Task task = plan.getTask(taskId);
                if (task == null) continue;

                // 跳过已完成或已跳过的任务
                if (task.getStatus() == Task.TaskStatus.COMPLETED ||
                    task.getStatus() == Task.TaskStatus.SKIPPED) {
                    continue;
                }

                // 执行任务
                boolean success = executeTask(task, plan);

                // 更新计划状态
                plan.printStatus();

                if (!success) {
                    // 任务失败
                    if (replanAttempts < MAX_REPLAN_ATTEMPTS) {
                        System.out.println("⚠️ 任务执行失败，尝试重新规划...");
                        replanAttempts++;
                        plan = planner.replan(plan, task.getError());
                        plan.printStatus();
                        break;  // 重新开始执行新计划
                    } else {
                        // 超过重新规划次数
                        plan.fail("任务 " + task.getId() + " 失败: " + task.getError());
                        return plan;
                    }
                }
            }

            // 检查是否所有任务都已完成
            if (plan.allTasksCompleted()) {
                plan.markCompleted();
                return plan;
            }
        }

        plan.fail("超过最大重新规划次数");
        return plan;
    }

    // 执行单个任务
    private boolean executeTask(Task task, ExecutionPlan plan) {
        task.markStarted();
        System.out.println("▶️ 执行任务: " + task.getDescription());

        try {
            // 构建任务执行上下文
            String context = buildTaskContext(task, plan);

            List<Message> messages = new ArrayList<>();
            messages.add(Message.system(EXECUTION_PROMPT));
            messages.add(Message.user(context));

            // LLM + 工具调用循环
            int iteration = 0;
            int totalPromptTokens = 0;
            int totalCompletionTokens = 0;
            
            while (iteration < MAX_TOOL_ITERATIONS) {
                iteration++;

                // 显示思考中状态
                System.out.print(" 思考中...");
                
                ChatResponse response = llmClient.chat(messages, toolRegistry.getToolDefinitions());

                // 清除思考中提示
                System.out.println("\r\r");
                
                // 累加 Token 使用量
                if (response.usage() != null) {
                    totalPromptTokens += response.usage().promptTokens();
                    totalCompletionTokens += response.usage().completionTokens();
                }

                if (response.hasToolCalls()) {
                    // 记录助手消息
                    messages.add(Message.assistant(response.content(), response.toolCalls()));

                    // 执行工具调用
                    for (ToolCall toolCall : response.toolCalls()) {
                        // 输出调用的具体工具和参数
                        System.out.println("🔧 调用工具: " + toolCall.function().name());
                        System.out.println("   参数: " + toolCall.function().arguments());
                        
                        String result = toolRegistry.executeTool(
                                toolCall.function().name(),
                                toolCall.function().arguments()
                        );
                        messages.add(Message.tool(result, toolCall.id()));
                    }
                } else {
                    // 没有工具调用，任务完成
                    task.markCompleted(response.content());
                    System.out.println("✅ 任务完成: " + task.getDescription());
                    
                    // 显示当前任务的 Token 总量
                    System.out.println(" Token使用总量：输入=" + totalPromptTokens +
                            ", 输出=" + totalCompletionTokens);
                    
                    return true;
                }
            }

            // 超过迭代次数
            task.markFailed("执行超过最大迭代次数");
            System.out.println("❌ 任务失败: " + task.getDescription());
            return false;

        } catch (IOException e) {
            task.markFailed(e.getMessage());
            System.out.println(" 任务失败: " + task.getDescription() + " - " + e.getMessage());
            return false;
        }
    }

    // 构建任务执行上下文
    private String buildTaskContext(Task task, ExecutionPlan plan) {
        StringBuilder sb = new StringBuilder();
        sb.append("请执行以下任务：\n\n");
        sb.append("任务ID: ").append(task.getId()).append("\n");
        sb.append("任务描述: ").append(task.getDescription()).append("\n");
        sb.append("任务类型: ").append(task.getType()).append("\n\n");

        // 附加上下文：已完成任务的结果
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

    // 构建最终结果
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
            case PENDING: return "⏸️";
            case RUNNING: return "▶️";
            case COMPLETED: return "✅";
            case FAILED: return "❌";
            case SKIPPED: return "⏭️";
            default: return "❓";
        }
    }
}
