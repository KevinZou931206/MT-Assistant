# 许可和第三方材料

Copyright (C) 2026 MT Assistant contributors

MT助手 的原创程序和网站源码按 GNU General Public License version 3 only（GPL-3.0-only）发布。完整条款见 [LICENSE](LICENSE)。项目不提供任何保证。安装包的 assets 目录附带本文件和许可证。Android 构建不需要项目维护者的签名材料。

## 仅限文字识别依赖的附加许可

Additional permission under GNU GPL version 3 section 7

The copyright holders of MT Assistant grant you additional permission to link or combine their covered work with the Google ML Kit Chinese Text Recognition library, its bundled recognition model, and the Google Play services and Firebase components required by that library, and to convey the resulting combination. This permission does not change the license of any third-party component or remove the obligation to provide the Corresponding Source for the covered work. It does not grant rights in Google's software.

这项许可仅针对上述文字识别组件的组合与分发，助手自身仍按 GPL 第 3 版提供对应源码。第三方软件不纳入本项目的授权范围。

## 依赖与素材

- AndroidX AppCompat、AndroidX Test 和 Gradle Wrapper 使用 [Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0)。应用包保留依赖自带的声明。构建工具和测试组件没有作为助手的业务逻辑发布。
- Google ML Kit 中文文字识别 16.0.0 随包提供模型。[ML Kit 条款和隐私说明](https://developers.google.com/ml-kit/terms)介绍端侧识别、SDK 指标与更新。Google 组件还适用相应的 [Android SDK 条款](https://developer.android.com/studio/terms)。公开版应用清单去掉了联网和网络状态权限。
- Spec Kit 的脚本、模板和技能保留 [GitHub 原许可](.specify/LICENSE)。
- 站点标题字形使用 [Ma Shan Zheng](https://github.com/googlefonts/mashanzheng) 的 Google Fonts 子集，遵循 [SIL Open Font License 1.1](docs/assets/OFL.txt)，字体由站点本地提供。
- 横幅与四枚模式图标由项目使用内置图像生成工具制作。未使用游戏海报、游戏截图或用户资料。游戏名称仅用于说明适配对象，本项目与游戏官方无隶属关系。
