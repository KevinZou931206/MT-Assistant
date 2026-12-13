# MT助手

面向《我叫MT》豆豆客户端的非官方玩家工具，支持 Android 7.0 及以上。免 ROOT 模式通过无障碍手势和本机画面识别执行任务。Windows 脚本仅支持场外助战。

**[介绍与使用指南](https://kevinzou931206.github.io/MT-Assistant/)** · **[下载 Android v1.8.9](https://github.com/KevinZou931206/MT-Assistant/releases/download/v1.8.9/MT-Assistant-1.8.9.apk)** · [版本及校验文件](https://github.com/KevinZou931206/MT-Assistant/releases/tag/v1.8.9) · [隐私说明](PRIVACY.md)

![MT助手原创插图](docs/assets/hero.webp)

## 四种模式

| 模式 | 用途 | 开始前请确认 |
| --- | --- | --- |
| 场外助战 | 逐槽核对英雄、属性和目标值，命中后确认保存 | 重置次数和勋章保留量，可先查当前属性 |
| 每日日常 | 按活动清单执行，跳过今日已完成项 | 活动时段、难度和购买体力开关 |
| 工会能量 | 扫荡普通 33-4，以剩余次数变化核算 | 与日常共用购买开关。余次不足 100 时停止 |
| 秘境宠物 | 自选包、秘境探索、属性识别与改名保护 | 召唤券、循环次数、保护及出售规则。只想查看时先关闭改名、保护和出售 |

## 安装与停止

1. 下载签名包，核对 SHA-256 后按系统提示安装。应用名为「MT助手·开源版」，包名为 `com.mt.zhuzhanhelper.oss`。它和早期调试版可并存，配置独立，请勿同时运行两个版本。
2. 进入右上角「权限」页，按需为正确的应用开启悬浮窗和无障碍。进入游戏后首次启动任务时按提示授权屏幕采集。
3. 选择任务并核对消耗上限，从游戏主页点击悬浮窗的「开始」。停止任务后，点 × 关闭悬浮窗并释放屏幕采集。

操作可能消耗游戏内资源。请遵守游戏规则，首次使用务必在场观察。如出现异常、未知提示或疑似重复扣费，请先停止并核对实际结果。

## 构建

需要 JDK 17、Android SDK 34、Build Tools 34.0.0 和首次联网下载依赖的环境。设置 ANDROID_HOME 或在 Android 工程中放置自己的 local.properties。以下命令在仓库根目录用 PowerShell 7 执行。

```powershell
pwsh -NoProfile -File tools/verify.ps1 -Clean
.\MtZhuzhanHelper\gradlew.bat -p MtZhuzhanHelper :app:assembleRelease
```

Linux 或 macOS 可执行 `./MtZhuzhanHelper/gradlew -p MtZhuzhanHelper testDebugUnitTest lintDebug assembleDebug assembleRelease`。构建产物位于 `MtZhuzhanHelper/app/build/outputs/apk/`，release 为未签名包，须用自己的密钥签名。自签名版本不能覆盖签名不同的安装包。

本项目不分发真实回放样本。缺少截图时，相应测试会明确跳过。运行隔离界面测试时使用 `-PisolatedReplay` 和专用测试设备。不要把含个人数据的测试 APK、日志或截图上传到仓库。参见[验收记录](specs/006-open-release/research.md)。

## Windows 助战

需要 Windows 中文 OCR 和 ADB。将 `config.example.json` 复制为 `config.json`，指定目标设备。示例槽位默认全部关闭。可用 `powershell.exe -NoProfile -File .\auto_zhuzhan.ps1 -CheckOnly` 先查当前属性。正式执行前自行检查每个槽位的目标与消耗限制。

## 开源许可

原创代码采用 [GNU GPL 第 3 版](LICENSE)（GPL-3.0-only）。[第三方说明](THIRD_PARTY.md)列出了适用于文字识别组件的有限附加许可和各组件声明。项目与游戏官方无隶属关系，不提供账号服务或运行结果保证。

开发约定见 [AGENTS.md](AGENTS.md)、[项目章程](.specify/memory/constitution.md) 与 [Spec Kit 需求](specs/006-open-release/spec.md)。
