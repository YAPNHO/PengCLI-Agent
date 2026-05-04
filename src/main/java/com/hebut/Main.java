package com.hebut;

import com.hebut.agent.Agent;
import com.hebut.agent.PlanExecuteAgent;
import com.hebut.llm.GLMClient;
import com.hebut.memory.MemoryEntry;
import com.hebut.memory.MemoryManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.List;
import java.util.Scanner;

public class Main {
    public static void main(String[] args) {
        printBanner();

        // 加载 API Key
        String apiKey = loadApiKey();
        if (apiKey == null || apiKey.isEmpty()) {
            System.err.println("❌ 错误: 未找到 GLM_API_KEY");
            System.exit(1); // 退出程序
        }

        // 创建 Agent
        GLMClient llmClient = new GLMClient(apiKey);
        MemoryManager memoryManager = new MemoryManager(llmClient);
        Agent agent = new Agent(llmClient, memoryManager);
        PlanExecuteAgent planAgent = new PlanExecuteAgent(llmClient, memoryManager);

        // 交互式循环
        Scanner scanner = new Scanner(System.in);
        System.out.println("💡 提示: 输入 '/plan' 进入规划模式, '/memory' 查看记忆状态, '/save 事实内容' 保存事实, 'clear' 清空历史, 'exit' 退出\n");

        while (true) {
            System.out.print("👤 你: ");
            String input = scanner.nextLine().trim();

            if (input.isEmpty()) continue;
            if (input.equalsIgnoreCase("exit")) break;
            if (input.equalsIgnoreCase("clear") || input.equalsIgnoreCase("/clear")) {
                System.out.println("\n🔍 [DEBUG] 开始执行 /clear 命令...");
                System.out.println("🔍 [DEBUG] 当前 conversationMemory 条目数: " + 
                    memoryManager.getConversationMemory().getAllEntries().size());
                System.out.println("🔍 [DEBUG] 当前长期记忆条目数: " + 
                    memoryManager.getLongTermMemory().getAllEntries().size());
                
                // 先提取关键事实到长期记忆（只提取一次）
                List<String> facts = memoryManager.extractAndStoreFacts();
                System.out.println("🔍 [DEBUG] 提取到的事实数量: " + facts.size());
                
                // 再清空两个 Agent 的历史
                agent.clearHistoryWithoutExtract();
                planAgent.clearHistoryWithoutExtract();
                
                System.out.println("🔍 [DEBUG] 清空后长期记忆条目数: " + 
                    memoryManager.getLongTermMemory().getAllEntries().size());
                System.out.println("🗑️ 历史已清空（关键事实已保存到长期记忆）\n");
                continue;
            }
            if (input.equalsIgnoreCase("/memory")) {
                System.out.println("\n" + memoryManager.getStatusReport() + "\n");
                continue;
            }
            if (input.startsWith("/save ")) {
                String fact = input.substring(6).trim();
                if (!fact.isEmpty()) {
                    agent.saveFact(fact);
                    planAgent.saveFact(fact);
                } else {
                    System.out.println("❌ 请提供要保存的事实内容\n");
                }
                continue;
            }
//            if (input.equalsIgnoreCase("/test-save")) {
//                // 测试直接保存到长期记忆
//                String testFact = "这是一个测试事实：我喜欢用Java编程";
//                System.out.println("🧪 测试保存事实: " + testFact);
//                memoryManager.getLongTermMemory().store(
//                    new com.hebut.memory.MemoryEntry(testFact,
//                        com.hebut.memory.MemoryEntry.MemoryType.FACT,
//                        java.util.Map.of("source", "test"))
//                );
//                System.out.println("✅ 测试保存完成，请检查 .paicli/memory/long_term_memory.json 文件\n");
//                continue;
//            }

            // 运行 Agent
            String response;
            if (input.equalsIgnoreCase("/plan")) {
                // 进入 Plan-and-Execute 模式
                System.out.print("📋 请输入复杂任务描述: ");
                String planInput = scanner.nextLine().trim();
                if (!planInput.isEmpty()) {
                    response = planAgent.run(planInput);
                } else {
                    response = "❌ 任务描述不能为空";
                }
            } else {
                // 默认使用 ReAct 模式
                response = agent.run(input);
            }
            System.out.println("🤖 Agent: " + response + "\n");
    }
}

    private static void printBanner() {
        System.out.println("""
        ╔══════════════════════════════════════════════════════════╗
        ║  ██████╗ ███████╗███╗   ██╗ ██████╗  ██████╗██╗     ██╗  ║
        ║  ██╔══██╗██╔════╝████╗  ██║██╔════╝ ██╔════╝██║     ██║  ║
        ║  ██████╔╝█████╗  ██╔██╗ ██║██║  ███╗██║     ██║     ██║  ║
        ║  ██╔═══╝ ██╔══╝  ██║╚██╗██║██║   ██║██║     ██║     ██║  ║
        ║  ██║     ███████╗██║ ╚████║╚██████╔╝╚██████╗███████╗██║  ║
        ║  ╚═╝     ╚══════╝╚═╝  ╚═══╝ ╚═════╝  ╚═════╝╚══════╝╚═╝  ║
        ║                  Java Agent CLI v1.0.0                   ║
        ╚══════════════════════════════════════════════════════════╝
        """);
    }

    private static String loadApiKey() {
        // 1. 先尝试从当前目录读取 .env
        File envFile = new File(".env");
        if (envFile.exists()) {
            String key = readApiKeyFromFile(envFile);
            if (key != null) return key;
        }
        
        // 2. 再尝试从环境变量读取
        return System.getenv("GLM_API_KEY");
    }

    private static String readApiKeyFromFile(File file) {
        try (BufferedReader br = new BufferedReader(new FileReader(file))) {
            String line;
            while ((line = br.readLine()) != null) {
                // 跳过注释和空行
                line = line.trim();
                if (line.startsWith("#") || line.isEmpty()) continue;
                
                // 查找 GLM_API_KEY=
                if (line.startsWith("GLM_API_KEY=")) {
                    return line.substring("GLM_API_KEY=".length()).trim();
                }
            }
        } catch (IOException e) {
            System.err.println("读取 .env 文件失败: " + e.getMessage());
        }
        return null;
    }
}