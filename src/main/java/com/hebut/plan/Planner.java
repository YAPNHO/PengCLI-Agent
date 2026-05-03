package com.hebut.plan;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hebut.llm.ChatResponse;
import com.hebut.llm.GLMClient;
import com.hebut.llm.Message;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public class Planner {
    private static final String PLANNING_PROMPT = """
            你是一个任务规划专家，负责将用户的复杂任务分解成可执行的步骤。
            
            请按照以下 JSON 格式输出执行计划（不要输出其他内容）：
            {
              "summary": "任务摘要",
              "tasks": [
                {
                  "id": "task_1",
                  "description": "任务描述",
                  "type": "PLANNING",
                  "dependencies": []
                },
                {
                  "id": "task_2",
                  "description": "任务描述",
                  "type": "FILE_READ",
                  "dependencies": ["task_1"]
                }
              ]
            }
            
            任务类型说明：
            - FILE_READ: 读取文件，获取信息
            - FILE_WRITE: 写入文件，输出结果
            - COMMAND: 执行命令，编译运行等
            - ANALYSIS: 分析结果，中间决策
            - VERIFICATION: 验证结果，检查正确性
            
            规划原则：
            1. 每个任务应该是一个明确的、可执行的步骤
            2. 合理设置任务依赖关系，形成 DAG，不要产生循环依赖
            3. 任务粒度适中，不要太粗也不要太细
            4. 每个任务必须有唯一的id（如 task_1, task_2）
            5. dependencies列出依赖的任务id
            6. 任务应该按执行顺序排列
            7. 复杂任务拆分为5-10个子任务
            """;

    private final GLMClient llmClient;
    private final ObjectMapper mapper;
    private final AtomicInteger planCounter = new AtomicInteger(0);

    public Planner(GLMClient llmClient) {
        this.llmClient = llmClient;
        this.mapper = new ObjectMapper();
    }

    // 创建执行计划
    public ExecutionPlan createPlan(String goal) throws IOException {
        // 1. 构建规划提示
        List<Message> messages = Arrays.asList(
                Message.system(PLANNING_PROMPT),
                Message.user("请为以下任务制定执行计划：\n" + goal)
        );

        // 2. 显示思考中状态
        System.out.print("🤔 思考中...");
        
        // 3. 调用 LLM 生成计划
        ChatResponse response = llmClient.chat(messages, null);

        // 4. 清除思考中提示
        System.out.println("\r\r");
        
        // 5. 显示 Token 使用量
        if (response.usage() != null) {
            System.out.println(" Token使用：输入=" + response.usage().promptTokens() +
                    ", 输出=" + response.usage().completionTokens());
        }

        // 6. 解析 JSON 计划
        return parsePlan(goal, response.content());
    }

    // 生成计划ID
    private String generatePlanId() {
        return "plan_" + planCounter.incrementAndGet();
    }

    // 解析 LLM 返回的 JSON 计划
    private ExecutionPlan parsePlan(String goal, String planJson) throws IOException {
        // 清理可能的 markdown 代码块
        String cleaned = planJson.replaceAll("```json\\s*", "")
                .replaceAll("```\\s*", "")
                .trim();

        // 提取 JSON 部分
        String json = extractJson(cleaned);

        JsonNode root = mapper.readTree(json);
        String summary = root.path("summary").asText("");
        JsonNode tasksNode = root.path("tasks");

        if (tasksNode.isMissingNode() || !tasksNode.isArray()) {
            throw new IOException("无效的计划格式：缺少 tasks 数组");
        }

        ExecutionPlan plan = new ExecutionPlan(generatePlanId(), goal);
        plan.setSummary(summary);

        // ID 映射表：LLM 生成的原始 ID -> 规范化的新 ID
        Map<String, String> idMapping = new HashMap<>();
        int taskIndex = 1;

        // 第一遍：创建任务，重新映射 ID
        for (JsonNode taskNode : tasksNode) {
            String originalId = taskNode.path("id").asText();
            String newId = "task_" + taskIndex++;
            idMapping.put(originalId, newId);

            String description = taskNode.path("description").asText();
            Task.TaskType type = parseTaskType(taskNode.path("type").asText());

            Task task = new Task(newId, description, type);
            plan.addTask(task);
        }

        // 第二遍：处理依赖关系（使用映射后的新 ID）
        for (JsonNode taskNode : tasksNode) {
            String originalId = taskNode.path("id").asText();
            String newId = idMapping.get(originalId);
            Task task = plan.getTask(newId);

            if (task != null && taskNode.has("dependencies")) {
                JsonNode depsNode = taskNode.get("dependencies");
                for (JsonNode depNode : depsNode) {
                    String originalDepId = depNode.asText();
                    String mappedDepId = idMapping.get(originalDepId);
                    // 验证依赖的任务是否存在
                    if (mappedDepId != null && plan.getTask(mappedDepId) != null) {
                        task.addDependency(mappedDepId);
                        plan.getTask(mappedDepId).addDependent(newId);
                    }
                }
            }
        }

        // 计算执行顺序
        if (!plan.computeExecutionOrder()) {
            throw new IOException("计划中存在循环依赖，无法生成执行顺序");
        }

        return plan;
    }

    // 重新规划（基于已完成的进度）
    public ExecutionPlan replan(ExecutionPlan failedPlan, String failureReason) throws IOException {
        // 构建上下文：已完成任务 + 失败原因
        String context = buildContext(failedPlan, failureReason);
        // 重新生成计划
        return createPlan(context);
    }

    // 构建重新规划的上下文
    private String buildContext(ExecutionPlan failedPlan, String failureReason) {
        StringBuilder sb = new StringBuilder();
        sb.append("原始目标：").append(failedPlan.getGoal()).append("\n\n");

        sb.append("执行进度：\n");
        for (Task task : failedPlan.getAllTasks()) {
            sb.append(String.format("- [%s] %s (%s)",
                    task.getStatus(), task.getDescription(), task.getType()));
            if (task.getStatus() == Task.TaskStatus.COMPLETED && task.getResult() != null) {
                sb.append("\n  结果: ").append(task.getResult());
            } else if (task.getStatus() == Task.TaskStatus.FAILED && task.getError() != null) {
                sb.append("\n  错误: ").append(task.getError());
            }
            sb.append("\n");
        }

        sb.append("\n失败原因：").append(failureReason);
        sb.append("\n\n请基于以上已完成的内容，重新制定剩余步骤的执行计划。");
        sb.append("避免重复已完成的工作，从失败点继续。");

        return sb.toString();
    }

    // 解析任务类型
    private Task.TaskType parseTaskType(String typeStr) {
        try {
            return Task.TaskType.valueOf(typeStr.toUpperCase());
        } catch (IllegalArgumentException e) {
            return Task.TaskType.COMMAND;  // 默认类型
        }
    }

    // 从 LLM 返回内容中提取 JSON
    private String extractJson(String content) {
        // 去除 markdown 代码块标记
        String json = content.trim();
        if (json.startsWith("```json")) {
            json = json.substring(7);
        } else if (json.startsWith("```")) {
            json = json.substring(3);
        }
        if (json.endsWith("```")) {
            json = json.substring(0, json.length() - 3);
        }

        // 找到 JSON 对象的边界
        int start = json.indexOf('{');
        int end = json.lastIndexOf('}');
        if (start != -1 && end != -1 && end > start) {
            return json.substring(start, end + 1);
        }

        return json.trim();
    }
}
