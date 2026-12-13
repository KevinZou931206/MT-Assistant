# 开发约定

- 先读 [.specify/memory/constitution.md](.specify/memory/constitution.md) 与 [.specify/feature.json](.specify/feature.json) 指向的需求、计划和任务。保留原始中文文档，实测差异写入对应 research.md。
- 用仓库中的 Spec Kit 命令处理下一项需求。按职责拆分配置、界面、采集、控制和三类运行器。Android 为主端，桌面脚本的同类决策须做兼容性复核。
- Windows 入口为 `pwsh -File tools/verify.ps1`。提交前核查测试跳过项和 Lint 报告。使用多个设备时 ADB 必须指定设备。
- 验证默认不消耗账号资源。截图、日志、用户配置、APK、密钥和本机路径不随源码提交。保留测试失败证据与可复现步骤，不能用降低判定标准来通过测试。
