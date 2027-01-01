# 第三方组件

仓库中的 Gradle Wrapper 由 Gradle 项目提供，沿用 [Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0)。原始声明随脚本及 Wrapper JAR 保留。

Minecraft、模组加载器、开发映射、其他模组及其资源均由各自的权利人提供。本项目的 MIT 许可仅覆盖本项目的原创代码、说明及自制资源。构建时下载的依赖按各自许可使用。

工坊贴图和设备模型由本项目的 `scripts/WorkshopArt.java` 生成。在仓库根目录用 JDK 21 执行 `java scripts/WorkshopArt.java` 可重新生成。配方引用上游物品和方块的标识符。发行包不包含上游模组本体、材质或音频。

## 上游配方与兼容说明

- [Create](https://github.com/Creators-of-Create/Create) — Copyright (c) The Create Team / The Creators of Create
- [Create: Aeronautics](https://github.com/Creators-of-Aeronautics/Simulated-Project) — Copyright (c) The Simulated Team / The Creators of Aeronautics

[完整第三方声明](THIRD_PARTY_NOTICES.md)列出了改编的配方、上游版本和适用范围。仓库保留 [Create 原许可](LICENSES/Create.md)、[航空学套件原许可](LICENSES/Aeronautics.md)和 [Gradle Wrapper 的 Apache 2.0 许可](LICENSES/Apache-2.0.txt)。两份上游许可随模组和源码 JAR 一起分发，构建工具许可随工程源码分发。
