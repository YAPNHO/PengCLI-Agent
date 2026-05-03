package com.hebut;

import com.hebut.agent.Agent;
import com.hebut.agent.PlanExecuteAgent;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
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
        Agent agent = new Agent(apiKey);
        PlanExecuteAgent planAgent = new PlanExecuteAgent(apiKey);

        // 交互式循环
        Scanner scanner = new Scanner(System.in);
        System.out.println("💡 提示: 输入 '/plan' 进入规划模式, 'clear' 清空历史, 'exit' 退出\n");

        while (true) {
            System.out.print("👤 你: ");
            String input = scanner.nextLine().trim();

            if (input.isEmpty()) continue;
            if (input.equalsIgnoreCase("exit")) break;
            if (input.equalsIgnoreCase("clear")) {
                agent.clearHistory();
                System.out.println("🗑️ 历史已清空\n");
                continue;
            }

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