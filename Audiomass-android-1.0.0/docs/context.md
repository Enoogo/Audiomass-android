# 项目上下文

## 阶段 0 · 2026-12-15

- 本地已有空目录 `Audiomass-android-1.0.0`，沿用它作为项目根目录。仓库审计结果见 [功能清单](audit.md)，许可证见 [LICENSE](../LICENSE) 和 [第三方通知](../THIRD_PARTY_NOTICES.md)。
- 上游为 [pkalogiros/audiomass](https://github.com/pkalogiros/audiomass)，分支 `production`，固定提交 `21f5ee1362a47be6f0dbe6e4969a15e43d21b044`。只读参考副本在 `D:\AndroidDevelopment\refs\audiomass-21f5ee1`，采用浅层部分克隆和按文件检出。工作树不完整是预期状态，勿将其当作待提交工程。
- 检索顺序为入口 index.html、事件和初始化 app.js、菜单 ui.js 与 ui-fx.js、对应处理函数。已核查的 15 份源码均列于审计表。后续按功能编号定位，避免重复通读。未启动 Web 应用或验证编解码质量。
- 单段编辑与多轨片段编排共享部分事件。多轨只允许一轨待录，部分效果需要转到单段编辑器。保留 E、F、M、R、S 编号供后续比对。工程、草稿和音频成品应分别验收。
- 重点风险为整段浮点缓冲与历史内存、混合采样率与声像、选区端点、工程往返、录音中断和导出参数。上游依赖许可证分立，本阶段未添加依赖。
- 当前只有文档及两份上游许可文件。无 Android 工程、构建任务、单元测试或 APK，尚未推送和发布。

## 阶段 1 · 2026-12-15

- [架构设计](architecture.md) 已覆盖阶段 0 的 24 项功能编号，包含引擎契约、混音规则、M3 配色、直接依赖及验证路线。当前为设计阶段，没有新增代码或依赖，未运行构建、单测或设备测试。
- 阶段 2 先建单 Activity 的 `:app`，用 Compose、Material 3 和 Navigation Compose 实现项目、编辑、多轨，以及关于与版权。阶段 3 再加入纯 Kotlin/JVM 的 `:audio-core`，由应用层适配平台 API。禁止将 Web Audio API 逐行移植。
- 构建建议为 minSdk 26、compileSdk 和 targetSdk 35、JDK 17、Gradle 8.13、AGP 8.13.2、Kotlin 与 Compose 编译插件 2.3.21、Compose BOM 2024.12.01。版本及许可证详见架构第 6 节。缓存中未见两项 2.3.21 插件目录，阶段 2 可能需要联网。先将 JAVA_HOME、ANDROID_HOME、GRADLE_USER_HOME 分别指向 `D:\AndroidDevelopment` 下的 jdk17、sdk、gradle-home。任何新增下载和临时工具仍放在该根目录下。
- 新工程暂用 48 kHz、双声道、Float32，Long 帧和左闭右开区间。磁盘分块存储，统一播放与离线混音。MediaExtractor / MediaCodec 解码，AudioTrack 播放，AudioRecord 录音。保留 AAudio 适配边界，暂不增加 NDK。WAV 优先，FLAC 需探测，MP3 编码与 .amss 互操作待验证。MediaMuxer 仅用于匹配的容器和编码。
- 阶段 2 的交付条件为实际运行 assembleDebug 成功。后续阶段按架构第 7 节逐项补测，目标数值不代表实测。最终推送目标为 [Enoogo/Audiomass-android](https://github.com/Enoogo/Audiomass-android)，APK 最终上传至其 GitHub Release。

## 后续约束

用户已授权连续执行至发布，无需逐阶段确认。禁用 XML 布局。每项新增依赖需说明许可、必要性和替代方案。

各阶段先给不超过 10 行的计划，完成后汇报改动、测试、问题和下一步。持续更新本文。工具调用遵守 30 次预算，连续两次无进展即停。使用 git ls-files、rg、sed -n 定位，每次最多读取 3 个源码文件，shell 输出经 head -c 4000 截断。排除 node_modules、dist、build、*.map、音频、二进制、锁文件和压缩包。下载放在 `D:\AndroidDevelopment`。有可构建项目后保持可编译，核心逻辑配单元测试，按实际运行结果汇报。

## 阶段 2

建立版本目录下的 Android 项目与 M3 三页导航、明暗色及许可页。实际 Gradle 8.13、AGP 8.8.0、Kotlin 2.1.0、SDK 35，assembleDebug 成功。根仓库为版本目录的父目录。模拟器和 SDK 安装在指定工具目录。

## 阶段 3

已加入纯 Kotlin audio-core 模块和 Android AudioEngine。工作副本为 48 kHz 双声道 Float32 分块文件，AudioTrack 使用 PCM16。支持导入新轨、追加、混音试听、跳转、循环和焦点暂停。9 项 JVM 测试通过，assembleDebug 成功。当前混音在独立 IO 协程同步读取工作文件，尚未分离预读线程。重采样为线性插值及简单低通，需进一步测量。设备验证留到阶段 6。

## 阶段 4

时间轴使用 256 帧一组的峰值索引和近距离逐样本显示，提供选区、移动、平移模式。支持剪切、复制粘贴、分割、交叉淡化、过零点、标记、轨道音量声像与排序、历史和本地草稿。16 个 JVM 测试通过，assembleDebug 成功。已启动 Android 35 独立模拟器 emulator-5580，留给整体验收。

## 阶段 5

实现 20 种片段处理、试听、峰值与 RMS 分析、AudioRecord、WAV、系统 FLAC / AAC / MP3 编码分支、AMSS 版本 1 核心字段和程序生成双轨示例。无新音频依赖。assembleDebug 通过，JVM 累计 23 项通过。AMSS 自往返通过，不代表与所有上游工程等价。未实现完整 LUFS、频谱工具、ID3、RNNoise、自动化和保调变速。MP3 只在设备提供编码器时出现。

## 阶段 6

详见 docs/acceptance.md。累计 24 项 JVM 测试通过，Debug 和 Release 构建成功。Android 35 模拟器完成安装、启动、静音播放、选区 WAV 导出回读、草稿保存和升级恢复。修正了草稿列表刷新。发布包为 AudioMass-Android-1.0.0.apk，versionCode 1，签名和下载目录位于仓库外。真实设备延迟、听感、录音、非 WAV 编码和完整 Web 工程互通未验证。

## 阶段 1.1 功能补齐 · 原生音频

复核上游 production 仍为 21f5ee1。LAME 源码 1f5cc94（GNU Library GPL v2）作为独立共享库提供离线 MP3，替代方案是仅使用设备编码器但覆盖率不足。RNNoise v0.1.1 6cbfd53（BSD-3-Clause）提供语音降噪，替代方案为简单噪声门。NDK 28.2.13676358、CMake 3.22.1 为编译工具，指定目录下单独存放。

## 阶段 1.1 核心音频

新增 K 加权积分响度与双门限、四倍插值真峰值估算、频谱与节拍分析、保调变速、接缝修复、去咔嗒、静音处理、无缝循环、增益包络和双二阶均衡器。核心 JVM 构建通过。NDK 编译与模拟器测试在界面接入后执行。

## 阶段 1.1 手机工作区

重排编辑和多轨页面，使用固定底部播放栏和分组工具面板。集成 32 种处理、预设、频谱图、节拍器与吸附、标记、轨道间移动、AIFF、HTTPS 直链及 ID3v2.3/v2.4 副本编辑。34 个 JVM 测试通过。Debug、Release、lintVital 与 APK v2 验签成功，原签名在 Android 35 覆盖安装并启动。

## 阶段 1.1 设备验收

在 Android 35 上恢复旧双轨草稿，检查横竖屏、32 个处理入口中的语音降噪、积分响度、节拍自动估算、MP3/FLAC 导出回读、M4A 导出与三轨工程往返。修改 LAME 标签信息后 8 秒示例回读为 8.000 秒。修正重名 MP3 后缀和横屏工具栏。最终同签名包 versionCode 2。真机录音听感、完整 Web 互通与长时间负载仍未验证。

## 阶段 1.1 交付复核

2026-12-16 补充单轨高度、拖动边缘自动滚动、片段改名、帮助面板及 AMSS 选择与视图字段。35 项 JVM 测试通过，最终签名包通过 lintVital、覆盖安装与启动，放大后拖选自动滚动已验证。更新记录和差异见 docs/acceptance-1.1.md。
