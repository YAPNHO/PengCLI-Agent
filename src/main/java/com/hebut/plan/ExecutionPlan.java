package com.hebut.plan;

import java.util.*;

public class ExecutionPlan {
    public enum PlanStatus {
        CREATED,        // 已创建
        EXECUTING,      // 执行中
        COMPLETED,      // 已完成
        FAILED,         // 失败
        CANCELLED       // 已取消
    }

    private final String id;
    private final String goal;           // 计划目标
    private final Map<String, Task> tasks;  // 所有任务
    private final List<String> executionOrder;  // 执行顺序
    private PlanStatus status;
    private String summary;
    private final long createdAt;
    private long startedAt;
    private long completedAt;

    public ExecutionPlan(String id, String goal) {
        this.id = id;
        this.goal = goal;
        this.tasks = new LinkedHashMap<>();
        this.executionOrder = new ArrayList<>();
        this.status = PlanStatus.CREATED;
        this.createdAt = System.currentTimeMillis();
        this.startedAt = 0;
        this.completedAt = 0;
    }

    // 添加任务
    public void addTask(Task task) {
        tasks.put(task.getId(), task);
    }

    // 添加任务到执行顺序
    public void addToExecutionOrder(String taskId) {
        if (tasks.containsKey(taskId) && !executionOrder.contains(taskId)) {
            executionOrder.add(taskId);
        }
    }

    // 计算执行顺序（使用拓扑排序）
    public boolean computeExecutionOrder() {
        executionOrder.clear();
        Set<String> visited = new HashSet<>();
        Set<String> visiting = new HashSet<>();

        for (Task task : tasks.values()) {
            if (!visited.contains(task.getId())) {
                if (!topologicalSort(task, visited, visiting)) {
                    return false;  // 有环
                }
            }
        }

        // 不需要反转，因为 add 是在递归返回时执行的（后序遍历），已经保证了依赖在前
        return true;
    }

    // 拓扑排序的递归实现
    private boolean topologicalSort(Task task, Set<String> visited, Set<String> visiting) {
        String id = task.getId();

        if (visiting.contains(id)) {
            return false;  // 有环，排序失败
        }
        if (visited.contains(id)) {
            return true;
        }

        visiting.add(id);

        // 递归处理所有依赖
        for (String depId : task.getDependencies()) {
            Task dep = tasks.get(depId);
            if (dep != null) {
                if (!topologicalSort(dep, visited, visiting)) {
                    return false;
                }
            }
        }

        visiting.remove(id);
        visited.add(id);
        executionOrder.add(id);
        return true;
    }

    // 获取任务
    public Task getTask(String taskId) {
        return tasks.get(taskId);
    }

    // 获取所有任务
    public Collection<Task> getAllTasks() {
        return Collections.unmodifiableCollection(tasks.values());
    }

    // 获取执行顺序中的下一个任务
    public Task getNextTask() {
        for (String taskId : executionOrder) {
            Task task = tasks.get(taskId);
            if (task != null && task.getStatus() == Task.TaskStatus.PENDING) {
                return task;
            }
        }
        return null;
    }

    // 获取所有可执行的任务
    public List<Task> getReadyTasks(TaskManager taskManager) {
        List<Task> readyTasks = new ArrayList<>();
        for (String taskId : executionOrder) {
            Task task = tasks.get(taskId);
            if (task != null && taskManager.isExecutable(task)) {
                readyTasks.add(task);
            }
        }
        return readyTasks;
    }

    // 开始执行计划
    public void markStarted() {
        if (status == PlanStatus.CREATED) {
            this.status = PlanStatus.EXECUTING;
            this.startedAt = System.currentTimeMillis();
        }
    }

    // 完成计划
    public void markCompleted() {
        this.status = PlanStatus.COMPLETED;
        this.completedAt = System.currentTimeMillis();
    }

    // 标记计划失败
    public void fail(String summary) {
        this.status = PlanStatus.FAILED;
        this.summary = summary;
        this.completedAt = System.currentTimeMillis();
    }

    // 取消计划
    public void cancel() {
        this.status = PlanStatus.CANCELLED;
        this.completedAt = System.currentTimeMillis();
    }

    // Getters
    public String getId() {
        return id;
    }

    public String getGoal() {
        return goal;
    }

    public PlanStatus getStatus() {
        return status;
    }

    public String getSummary() {
        return summary;
    }

    public void setSummary(String summary) {
        this.summary = summary;
    }

    public List<String> getExecutionOrder() {
        return Collections.unmodifiableList(executionOrder);
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public long getStartedAt() {
        return startedAt;
    }

    public long getCompletedAt() {
        return completedAt;
    }

    // 获取执行耗时
    public long getDuration() {
        if (startedAt == 0) return 0;
        if (completedAt == 0) return System.currentTimeMillis() - startedAt;
        return completedAt - startedAt;
    }

    // 获取任务数量
    public int getTaskCount() {
        return tasks.size();
    }

    // 获取已完成任务数量
    public int getCompletedTaskCount() {
        return (int) tasks.values().stream()
                .filter(task -> task.getStatus() == Task.TaskStatus.COMPLETED)
                .count();
    }

    // 检查是否所有任务都已完成
    public boolean allTasksCompleted() {
        return tasks.values().stream()
                .allMatch(task -> 
                    task.getStatus() == Task.TaskStatus.COMPLETED || 
                    task.getStatus() == Task.TaskStatus.SKIPPED
                );
    }

    // 检查是否有任务失败
    public boolean hasFailed() {
        return tasks.values().stream()
                .anyMatch(t -> t.getStatus() == Task.TaskStatus.FAILED);
    }

    // 打印计划状态
    public void printStatus() {
        System.out.println("\n========== 执行计划 ==========");
        System.out.println("ID: " + id);
        System.out.println("目标: " + goal);
        System.out.println("状态: " + status);
        System.out.println("任务数: " + getTaskCount() + " (已完成: " + getCompletedTaskCount() + ")");
        System.out.println("耗时: " + getDuration() + "ms");
        
        if (summary != null) {
            System.out.println("总结: " + summary);
        }
        
        System.out.println("\n任务列表:");
        for (String taskId : executionOrder) {
            Task task = tasks.get(taskId);
            if (task != null) {
                String icon = getTaskStatusIcon(task.getStatus());
                System.out.printf("  %s %s [%s]%n", icon, task.getDescription(), task.getStatus());
            }
        }
        System.out.println("=============================\n");
    }

    private String getTaskStatusIcon(Task.TaskStatus status) {
        switch (status) {
            case PENDING: return "⏸️";
            case RUNNING: return "▶️";
            case COMPLETED: return "✅";
            case FAILED: return "❌";
            case SKIPPED: return "⏭️";
            default: return "❓";
        }
    }

    @Override
    public String toString() {
        return "ExecutionPlan{" +
                "id='" + id + '\'' +
                ", goal='" + goal + '\'' +
                ", status=" + status +
                ", tasks=" + getTaskCount() +
                ", duration=" + getDuration() + "ms" +
                '}';
    }
}
