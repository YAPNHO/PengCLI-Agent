package com.hebut.plan;

import java.util.*;
import java.util.stream.Collectors;

public class TaskManager {
    private final Map<String, Task> tasks;
    private int taskCounter;

    public TaskManager() {
        this.tasks = new LinkedHashMap<>();
        this.taskCounter = 0;
    }

    // 创建任务
    public Task createTask(String description, Task.TaskType type) {
        String taskId = "task_" + (++taskCounter);
        Task task = new Task(taskId, description, type);
        tasks.put(taskId, task);
        return task;
    }

    // 添加依赖关系
    public void addDependency(String taskId, String dependencyId) {
        Task task = tasks.get(taskId);
        Task dependency = tasks.get(dependencyId);
        
        if (task != null && dependency != null) {
            task.addDependency(dependencyId);
            dependency.addDependent(taskId);
        }
    }

    // 获取任务
    public Task getTask(String taskId) {
        return tasks.get(taskId);
    }

    // 获取所有任务
    public Collection<Task> getAllTasks() {
        return Collections.unmodifiableCollection(tasks.values());
    }

    // 检查任务是否可执行（所有依赖都已完成）
    public boolean isExecutable(Task task) {
        if (task.getStatus() != Task.TaskStatus.PENDING) return false;
        for (String depId : task.getDependencies()) {
            Task dep = tasks.get(depId);
            if (dep == null || dep.getStatus() != Task.TaskStatus.COMPLETED) {
                return false;
            }
        }
        return true;
    }

    // 获取所有可执行的任务
    public List<Task> getReadyTasks() {
        return tasks.values().stream()
                .filter(this::isExecutable)
                .collect(Collectors.toList());
    }

    // 获取所有未完成的任务
    public List<Task> getPendingTasks() {
        return tasks.values().stream()
                .filter(task -> task.getStatus() == Task.TaskStatus.PENDING)
                .collect(Collectors.toList());
    }

    // 获取所有正在运行的任务
    public List<Task> getRunningTasks() {
        return tasks.values().stream()
                .filter(task -> task.getStatus() == Task.TaskStatus.RUNNING)
                .collect(Collectors.toList());
    }

    // 检查是否所有任务都已完成
    public boolean allCompleted() {
        return tasks.values().stream()
                .allMatch(task -> 
                    task.getStatus() == Task.TaskStatus.COMPLETED ||
                    task.getStatus() == Task.TaskStatus.SKIPPED
                );
    }

    // 检查是否有任务失败
    public boolean hasFailed() {
        return tasks.values().stream()
                .anyMatch(task -> task.getStatus() == Task.TaskStatus.FAILED);
    }

    // 跳过因依赖失败而无法执行的任务
    public void skipDependentOnFailed() {
        boolean changed = true;
        while (changed) {
            changed = false;
            for (Task task : tasks.values()) {
                if (task.getStatus() == Task.TaskStatus.PENDING) {
                    for (String depId : task.getDependencies()) {
                        Task dep = tasks.get(depId);
                        if (dep != null && (dep.getStatus() == Task.TaskStatus.FAILED ||
                                            dep.getStatus() == Task.TaskStatus.SKIPPED)) {
                            task.markSkipped();
                            changed = true;
                            break;
                        }
                    }
                }
            }
        }
    }

    // 打印任务状态
    public void printStatus() {
        System.out.println("\n========== 任务状态 ==========");
        for (Task task : tasks.values()) {
            String statusIcon = getStatusIcon(task.getStatus());
            System.out.printf("%s %s [%s]%n", statusIcon, task.getDescription(), task.getStatus());
        }
        System.out.println("=============================\n");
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

    // 清空所有任务
    public void clear() {
        tasks.clear();
        taskCounter = 0;
    }

    // 获取任务数量
    public int size() {
        return tasks.size();
    }
}
