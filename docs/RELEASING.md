# 发布与第三方署名

## 发布页文案

> **机械动力：故障学 / Create: Faults** 是由 Create: Faults contributors 开发和维护的社区附属。为机械动力加入纯度、精度、磨损、故障和维修机制。
>
> 联系维护者或反馈问题，请发邮件至 [pn_industry@163.com](mailto:pn_industry@163.com)。
>
> 本模组不是 Minecraft 官方产品，未经 Mojang 或 Microsoft 批准，与二者无关联。项目独立于 Create 与航空学团队。
>
> **Not an official Minecraft product. Not approved by or associated with Mojang or Microsoft.**
>
> 项目采用 MIT 许可。部分配方改编自 Create 和航空学套件，原作者为 The Create Team / The Creators of Create 及 The Simulated Team / The Creators of Aeronautics。完整许可和署名随包提供。
>
> 适配 Minecraft 1.21.1、NeoForge 21.1.247 和 Create 6.0.10-280。航空学套件 1.3.2 与 Sable 2.0.6 为可选联动。请单独安装所需依赖。

请在项目主页和发布页保留以上署名、联系邮箱和非官方声明，参见 [Minecraft 使用指南](https://www.minecraft.net/en-us/usage-guidelines)。GitHub Issues 可用于跟踪缺陷。提交代码时可使用 [GitHub 提供的 noreply 地址](https://docs.github.com/en/account-and-profile/reference/email-addresses-reference)，避免在公开提交记录中留下私人邮箱。

## 交付内容

以下清单适用于从本次署名修订后的源码构建的文件。已发布的 [v0.15.3](https://github.com/Paralogos014/create-faults/releases/tag/v0.15.3) 安装包仍在 META-INF 目录内保留当时的许可和第三方声明。两次构建的校验值不同。

- **安装包** 使用 `create-faults-0.15.3.jar`。上传前核对 SHA-256，确认 `META-INF/neoforge.mods.toml` 声明 MIT。
- **源码仓库** 可通过 Gradle 生成 `create-faults-0.15.3-project.zip`，其中包含构建配置、测试、文档、脚本和 Gradle Wrapper。保留 `gradlew`、`gradlew.bat` 的原版权头和 [Apache 2.0 许可](../LICENSES/Apache-2.0.txt)。[Gradle 官方 Wrapper 校验值](https://gradle.org/release-checksums/) 可用于核对二进制文件。
- **源码 JAR** 对应 IDE 使用的主源码与资源，不包括完整构建工程。
- **勿上传工作目录全集**。上游参考源码、反编译文件、运行时依赖、测试世界、客户端设置、带本机路径的构建日志和其他独立工程均不在源码 ZIP 内。游戏本体和其他模组请通过各自的正式渠道获取。参见 [Minecraft EULA](https://www.minecraft.net/en-us/eula)。

## 许可范围

本项目的原创内容使用 [MIT](../LICENSE)。发布源码、二进制及后续修改版时保留版权和许可文本。模组 JAR 和源码 JAR 根目录均含 `LICENSE`、[第三方声明](../THIRD_PARTY_NOTICES.md)、[Create 原许可](../LICENSES/Create.md) 和[航空学原许可](../LICENSES/Aeronautics.md)。两份上游许可分别取自构建对应的 Create 完整发行包与航空学套件发行包。

- 29 条代用配方包括 17 条 Create、6 条 Aeronautics、4 条 Simulated、2 条 Offroad 变体，另有 8 条顶层 Create 校准配方。部分变体沿用上游合成布局和材料键，按改编数据保留上游 MIT 声明。两家上游的资源目录另行保留所有权利。模组自制贴图的生成脚本见 [WorkshopArt.java](../scripts/WorkshopArt.java)。
- NeoForge、Create、航空学及 Sable 均未内嵌。Sable 的 [PolyForm Shield 1.0.0](https://polyformproject.org/licenses/shield/1.0.0) 包括非竞争及再分发条款。当前仅做联动并追加本模组自己的标签条目。若以后复制代码、提取贴图、嵌套 JAR 或打包整合包，应重新核对对应版本的许可和分发条件。
- 文档截图用于展示玩法。画面里属于游戏和其他模组的图标、名称与素材不由本项目重新授权。

## 构建与核对

在 JDK 21 环境中运行。依赖解析或源码生成可能需要网络。

```powershell
.\gradlew.bat build sourceDistribution
.\gradlew.bat -Paeronautics test
```

在构建目录 `build/` 下的 `libs/` 取得两个 JAR，在 `distributions/` 取得工程 ZIP。`verifyReleaseJar` 会检查两份 JAR 的署名文件、许可标记、额外依赖包、外部类及测试内容。打包完成后再确认工程 ZIP 中只有预期文件，上传前检查实际发布平台的依赖、许可和联系方式设置。
