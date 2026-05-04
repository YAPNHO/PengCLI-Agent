# PengCLI Agent
基于Java实现的Agent CLI

### 更新日志
20260502 PengCLI Agent第一版，修改内容：实现ReAct和tool call。主要功能：可以执行Shell命令，读取、写入、创建文件和结构。


20260503 PengCLI Agent第二版，修改内容：实现Plan-and-Execute模式，先让 LLM 制定完整计划，然后按步骤执行，中间不再反复询问 LLM，使用DAG（有向无环图）来表示依赖关系。
