# AudioMass Android 架构设计

> 阶段 2 实际构建基线覆盖下文拟定版本。Gradle 8.13、AGP 8.8.0、Kotlin 与 Compose 编译器 2.1.0、JDK 17、SDK 35 已通过 assembleDebug。采用本机已有编译器组合以减少下载。另显式固定 AndroidX Core KTX 1.15.0（Apache-2.0）统一 Activity 与 Compose 所需版本，备选为仅依赖传递解析。其余应用依赖按第 6 节，Apache 许可正文见 NOTICE.md。

阶段 1 · 2026-12-15 · 设计基线，尚未实现或编译

依据 [阶段 0 功能清单](audit.md) 设计原生编辑器。首个可验证闭环是打开本地音频、播放、叠加第二条轨道、混音并试听。单段编辑和多轨编排共用同一条时间轴与渲染逻辑，避免预览与成品采用不同的混音规则。

## 1. 模块与所有权

阶段 2 仅建立 Android 应用模块 `:app`，先用界面空态验证导航。阶段 3 增加纯 Kotlin/JVM 模块 `:audio-core`。依赖方向为 `:app → :audio-core`。Android 适配器暂放在应用内，通过构造参数注入，核心模块不导入 Android、Compose、URI 或编解码器类型。

| 边界 | 持有内容 | 对外职责 |
| --- | --- | --- |
| app/ui | 单 Activity、Compose 页面、主题、波形 Canvas | 展示状态，发送用户意图。系统文件选择器和权限请求留在界面层。 |
| app/session | 导航图共享的 EditorViewModel、会话控制器 | 串行提交编辑命令，管理撤销、重做和作业。配置变化后继续使用同一会话。 |
| audio-core/model | Project、Track、Clip、SourceRef、Marker、Selection | 以不可变快照表达项目，校验素材范围、录音待命和选区。 |
| audio-core/render | RenderPlan、BlockMixer、效果处理器、峰值索引算法 | 在指定帧范围内向调用方提供的缓冲区写入 PCM，可用合成样本在 JVM 验证。 |
| app/audio | AndroidAudioEngine、解码器、输出设备、采集器 | 独占并释放平台资源，处理音频焦点、设备变化、格式协商和任务取消。 |
| app/storage | 素材仓库、草稿、工程读写、导出目标 | 将平台文件句柄映射为内部 ID，统一管理临时文件、持久化与空间预算。 |

### 音频引擎接口

以下是拟定的 Kotlin 契约。表中类型用于界定责任，阶段 3 才创建源码。界面只能通过会话控制器驱动引擎，不能直接持有设备实例。

| 接口 | 操作 | 约束 |
| --- | --- | --- |
| AudioEngine | install(plan)、play(range, loop)、pause()、seek(frame)、stop()、close() | 对外提供只读 StateFlow。安装成功才切换版本。关闭幂等，停止回到播放起点，暂停保留位置。 |
| Importer / PcmSource | importSource(inputId)、readFrames(start, count, destination) | 返回实际有效帧数。流末尾允许短读，损坏或缺页显式报错。文件访问由读取线程负责。 |
| BlockRenderer | render(plan, start, frames, target) | 先清零目标，再累加有效片段。不更改项目，效果状态归单次渲染会话。 |
| PlaybackSink | open(format)、write(block)、flush()、position()、close() | 返回实际写入帧数，处理部分写入。设备重建后建立新的帧位置基准。 |
| Recorder | start(trackId, startFrame)、finish()、cancel() | 只有 finish 成功才提交新片段。取消不改变原工程。 |
| Exporter | export(snapshot, range, spec, outputId) | 冻结版本、上报进度，支持取消。区分渲染、编码和文件写入失败。 |

**状态与并发**　播放状态为空、就绪、播放、暂停、故障。导入、录音、导出有独立的作业 ID 和进度，避免导出进度覆盖播放位置。首版录音、导入提交及导出互斥，录音前暂停播放。单写入者更新项目版本，后台任务带版本返回，旧结果不得覆盖新项目。拖动只修改预览，抬手才形成一次历史记录。

**生命周期**　编辑器切换页面不销毁会话，关闭工程或清除 ViewModel 时取消任务、等待线程退出、释放设备与文件句柄。初版仅前台播放、录音。应用确实退到后台时暂停播放、收尾录音并保存可恢复状态，旋转屏幕不等同于离开应用。焦点申请失败、失焦或耳机断开时暂停，交由用户恢复。Android 15 及以上目标版本需要考虑顶层应用或前台服务的[音频焦点限制](https://developer.android.com/media/optimize/audio-focus)。

## 2. 时间轴与混音约定

- 新工程暂定 **48 kHz、双声道总线、Float32 PCM**。项目时间统一为 Long 帧，范围采用左闭右开。毫秒、像素和节拍仅用于显示与输入，提交命令时一次换算。与上游按首片段取采样率的做法存在差异，导入工程时保留源采样率和时间信息。
- Source 记录原始格式、帧数、内部素材 ID 与可重建的缓存。Clip 记录轨道、时间轴起点、素材入点、长度、淡入淡出及效果参数。入点和长度均以统一采样率下的帧表示。复制与修剪共享素材，单段编辑也以片段引用或新素材版本表示。
- Track 保存顺序、名称、音量、声像、静音、独奏及录音待命。全工程最多一轨待录。标记区分单段和多轨上下文。历史记录保存命令前后的引用，按实际占用裁剪。当前工程、历史、剪贴板和后台作业均释放引用后才能回收对应素材。

### 每块的计算顺序

1. 仅遍历与输出块相交的片段。有效起点为块起点、片段起点和选区起点的最大值，终点取各终点最小值。起点大于等于终点则跳过。读取位置为素材入点加有效起点减片段起点。
2. 静音轨始终无声。存在任意独奏标记时仅保留未静音的独奏轨。单声道复制到左右声道，立体声保留左右通道。多于两声道的输入首版提示不支持，避免隐式丢弃通道。
3. 依次处理片段效果、淡化包络、轨道音量和声像，累加到左右总线后乘主音量。首版声像 p 在 −1 到 1 之间，左右系数分别为 `1 − max(p, 0)`、`1 + min(p, 0)`。中间位置两侧均为 1。交叉淡化先用互补线性包络，覆盖重叠段的普通淡化，避免重复衰减。
4. 混音过程中保留浮点余量，计量器显示过载。设备输出和整数编码前统一限幅，32 位浮点 WAV 保留有限的超幅值。所有输出拒绝非有限样本。预览、播放和导出共享上述计算顺序，分别持有效果器状态。跳转和循环时重置并按需预热有历史的效果器。

**可复算样例**　测试采样率与工程一致。左、右两个通道均使用同一组值。片段 A 在第 0 帧起连续 4 帧为 0.5，片段 B 在第 2 帧起连续 3 帧为 0.25。单位增益、居中、无淡化时，渲染范围 [1, 5) 的单侧结果应为 [0.5, 0.75, 0.75, 0.25]。静音 B 后应为 [0.5, 0.5, 0.5, 0]。这是后续单测的期望值。

## 3. 音频管线和平台选型

| 环节 | 决策与边界 | 依据 |
| --- | --- | --- |
| 打开 | 系统文件选择器取得 URI，使用 ContentResolver。无法随机访问时，检查剩余空间后复制到应用私有临时区。按需保留授权或导入持久副本，授权失效时允许重新关联。 | [系统文档选择器](https://developer.android.com/training/data-storage/shared/documents-files/)、[MediaExtractor](https://developer.android.com/reference/android/media/MediaExtractor) |
| 解码 | MediaExtractor 选中首条可解码音轨，压缩帧交给 MediaCodec。原始 PCM 走显式格式检查。跟随实际输出格式、偏移量及有效长度，处理格式变更，输入结束后继续排空输出。 | [MediaCodec 原始音频格式](https://developer.android.com/reference/android/media/MediaCodec) |
| 播放 | 首选 AudioTrack 的 MODE_STREAM，以 Kotlin 推送混音块。根据设备最小缓冲和实测欠载调整队列，设备拒绝浮点时转 PCM16。跳转先暂停、清队列并丢弃旧版本的块。 | [AudioTrack](https://developer.android.com/reference/android/media/AudioTrack) |
| 低延迟备选 | AAudio 是 Android 8 起提供的原生 C 接口。当前不引入 NDK、JNI 或 Oboe。若真机重复测得欠载或交互延迟超标，先定位解码、调度和输出瓶颈，再决定是否替换 PlaybackSink。 | [AAudio](https://developer.android.com/ndk/guides/audio/aaudio/aaudio) |
| 采集 | 用户点击录音后才请求 RECORD_AUDIO。用 AudioRecord 读取单声道 PCM16，优先 48 kHz，初始化失败再探测 44.1 kHz。检查初始化结果、短读、权限撤销和设备断开。 | [AudioRecord](https://developer.android.com/reference/android/media/AudioRecord) |
| 封装 | MediaMuxer 用于受支持的编码流与容器组合。若后续提供 AAC/M4A，先用 MediaCodec 编码 AAC，取得输出格式后添加音轨，再按递增时间戳封装为 MPEG-4。该选项不替代上游的三种格式。 | [MediaMuxer](https://developer.android.com/reference/android/media/MediaMuxer)、[平台格式表](https://developer.android.com/media/platform/supported-formats) |

### 缓存和实时路径

导入时在后台按块把支持的 PCM16 或 Float32 规范化，跨块保存重采样相位。原始素材与工程工作副本分开。降采样需先低通抗混叠，首版的重采样实现须通过频率与边界测试。阶段 3 可先完成同采样率闭环，再验证 44.1 kHz 到 48 kHz 的常见转换。

| 线程或任务 | 工作 | 边界 |
| --- | --- | --- |
| 主线程 | 导航、手势、权限和状态展示 | UI 只订阅可见范围峰值、播放时间及电平。禁止传递完整 PCM。 |
| 解码与预读 | 解码、重采样、写入分块文件、构建多级最小值与最大值索引 | 限制并发和内存缓存。优先服务播放窗口，波形缺页可稍后重绘。 |
| 混音与输出 | 预分配块、有限队列、独立输出线程 | 热路径不做文件访问、锁等待、日志或对象分配。输出线程允许设备写入阻塞，按实际写入数重试。 |
| 录音与离线作业 | 采集与落盘分离。离线渲染按块检查取消标记 | 录音队列满时停止并提示可恢复长度。导出独立读取冻结快照，不占用播放队列。 |

初始调参取每块 512 帧、预备 4 块，48 kHz 下每块约 10.67 ms，四块双声道 Float32 样本合计 16 KiB。队列时长不等于端到端延迟。内存 PCM 缓存上限暂取 32 MiB，可按设备下调。播放指针依设备已播放帧推算，区分已提交与实际播放。欠载记录计数并重新预缓冲，避免悄悄跳过素材。

一小时双声道工作副本约 1.29 GiB。导入前估算工作副本、原始副本和导出暂存占用，时长未知时逐块复查，磁盘不足可取消并清理本次未完成文件。已保存工程不能只引用可能被系统清理的缓存。

## 4. 编辑、持久化与格式边界

**效果器**　试听使用临时参数，确认后形成一条编辑命令，取消恢复原计划。增益、淡化、极性和声道转换按块处理。均衡、压缩、延迟、混响等需跨块保留状态。归一化先扫描目标范围再应用增益。反向、移除静音和变速等改变读取次序或长度的操作生成新素材版本，显式更新片段长度与标记。保留原始素材用于撤销。语音降噪和音高保持需单独验证算法及许可。

**录音**　准备好待录轨和光标位置后启动采集，默认关闭麦克风回放。采集写入私有临时文件，停止后校验帧数并统一采样率，再一次性插入片段。权限拒绝、无可用输入、零帧或用户取消均不新增片段。异常中断时保留可恢复的有效数据并明确提示，旧工程仍可打开。

| 操作 | 保存内容与约束 |
| --- | --- |
| 本地草稿 | 应用私有目录内保存带版本的项目清单、素材引用和必要的持久副本。清单先写临时文件并校验，再替换同目录旧版本。只把项目 ID、导航和视口等小状态交给 SavedStateHandle。 |
| 多轨工程 | 独立的工程读写器处理上游 .amss 版本 1。校验标识、长度、索引、声道、帧数和对齐，再分块读写素材。保留共享引用、入出点、交叉淡化、节拍、拍号和标记。未知版本拒绝覆盖。通过双向往返验证前不标称兼容。 |
| 音频成品 | 固定工程版本与选区，渲染到私有暂存文件并完成校验，再向系统创建的目标写入。取消或失败时清理本次暂存，若文档提供方无法删除半成品，提示位置。只有目标关闭成功才报完成。 |

按 [Android 媒体格式表](https://developer.android.com/media/platform/supported-formats) 区分解码、编码与封装能力。界面只开放实际可用的编码选项。

| 输出 | 计划 | 验收重点 |
| --- | --- | --- |
| WAV | 首先实现 PCM16，随后增加 PCM24、Float32。直接写 RIFF/WAVE，按实际采样率填头，TPDF 抖动只用于 PCM16。 | 单声道取双侧平均，支持选区。校验长度、量化边界和读回误差。超过 RIFF 32 位长度上限时提前提示分段。 |
| FLAC | 探测 MediaCodec 编码器及可用参数，验证能产出独立 FLAC 文件。仅在支持时显示压缩等级。 | 检查流头、时长和解码后样本。不可用时提示并保留 WAV 选项。 |
| MP3 | 平台格式表未保证编码器。保留 128、192、256 kbps 需求，阶段 5 评估可分发编码方案。 | 需要另行核对编码器许可、构建及分发条件。未引入 LAME，禁止用改扩展名的方式替代编码。 |

## 5. Jetpack Compose 与 Material 3

采用单 Activity、Navigation Compose 和 [Material 3](https://developer.android.com/develop/ui/compose/designsystems/material3)。全部界面使用 Kotlin Compose。AndroidManifest 等平台配置与布局分开，不创建 XML 布局。阶段 2 的空态只提供有效导航和说明，尚未接通的操作禁用并给出原因。

- **项目**　显示打开本地文件、新工程、近期草稿和恢复入口。应用内“关于”展示上游链接、版权和第三方通知。
- **编辑**　顶栏放项目名、撤销、重做与导出。主体为时间标尺、波形和选区，下方固定播放控制与时间读数。选择片段后出现剪切、复制、粘贴、分割、淡化和效果操作。
- **多轨**　与编辑页共享工程和播放位置。轨头固定，时间轴同步滚动，混音器使用底部面板或宽屏侧栏。选中片段可进入单段编辑，返回后保留选中项与视口。
- **导航及返回**　窄屏使用 NavigationBar，窗口可用宽度达到 600 dp 时改用 NavigationRail，达到 840 dp 时并排显示属性面板。录音、效果、导出为当前工程的任务面板。返回优先关闭面板或取消预览，再返回上一页。离开未保存工程前提供保存、放弃与继续编辑选项。

### 主题与可访问性

默认随系统切换浅色和深色，支持手动选择。Android 12 及以上可选动态色用于普通控件。为保持选区、录音与播放位置可辨，编辑画布保留成组的专用配色。

| 角色 | 浅色 | 深色 | 应用 |
| --- | --- | --- | --- |
| surface / onSurface | #F7FAF9 / #171D1C | #101514 / #DFE4E1 | 背景与正文 |
| primary / onPrimary | #006B5E / #FFFFFF | #77DAC6 / #00382F | 主按钮与文字，波形使用 primary |
| 选区底色 | #BCEDE2 | #154D44 | 选区加边界与拖动柄 |
| 播放指针 | #8D4300 | #FFB77D | 竖线加顶部三角 |
| error | #BA1A1A | #FFB4AB | 错误文字，录音同时显示圆点和计时 |

主标题用 titleLarge，轨名用 titleMedium，正文用 bodyMedium，时间读数用等宽数字。面板圆角 16 dp，间距按 4 dp 递增。[触控目标](https://developer.android.com/develop/ui/compose/accessibility/api-defaults)至少 48 dp。单指拖动空白区平移，双指缩放以手势中心为锚，选区手柄优先响应拖动。提供精确时间输入和可访问性操作，TalkBack 可读出轨名、状态、起止时间，避免逐帧播报。静音、独奏与待录同时显示文字或图标状态。

静态颜色按 sRGB 相对亮度计算。正文与背景对比度浅色 16.27∶1、深色 14.33∶1，波形与选区底色分别为 5.01∶1、5.80∶1。透明叠层、动态色和实际可读性仍需界面验证。

## 6. 构建与依赖清单

**建议基线**　minSdk 26、compileSdk 35、targetSdk 35、JVM 17。以本机现有平台和 GitHub APK 分发为起点。最低版本与项目采样率均为设计选择。构建使用 Gradle Kotlin DSL。所有下载、SDK 和 Gradle 缓存都放在 `D:\AndroidDevelopment`，其中用户缓存使用 `gradle-home`。项目不提交机器绝对路径、构建缓存和签名凭据。

本机目录与文本元数据确认 JDK 17.0.21、Gradle 8.13、SDK 35、Build Tools 35.0.0 及多项缓存版本。按 [AGP 8.13 兼容说明](https://developer.android.com/build/releases/agp-8-13-0-release-notes?hl=en)、[Kotlin Gradle 兼容表](https://kotlinlang.org/docs/gradle-configure-project.html) 和 [Compose 编译器配置](https://developer.android.com/develop/ui/compose/setup-compose-dependencies-and-compiler) 选取以下组合。Kotlin 与 Compose 编译器插件 2.3.21 尚未在本机对应插件缓存中看到，阶段 2 可能需下载。目录存在不表示构建验证成功。

本阶段没有新增实际依赖。下表为计划直接使用的工具、库及测试依赖。版本均拟固定，不使用动态版本。AndroidX、AGP、JUnit 等许可按本机 POM 和项目声明记录，发布前需要按实际解析结果复核传递依赖与 NOTICE。

| 依赖与计划版本 | 许可 | 用途 | 备选及代价 |
| --- | --- | --- | --- |
| [Gradle](https://github.com/gradle/gradle) 8.13、com.android.application 8.13.2 | Apache-2.0 | 构建、资源处理和 APK 打包 | 改用另一套匹配的 Gradle 与 AGP，需复测构建 |
| [Kotlin](https://github.com/JetBrains/kotlin) Android、JVM、Compose 编译插件和 stdlib 2.3.21 | Apache-2.0 | 编译应用、Compose 和纯 JVM 核心 | 换用兼容版本并同步编译插件，保留 Kotlin |
| [AndroidX](https://github.com/androidx/androidx) activity-compose 1.9.3 | Apache-2.0 | Compose 宿主、系统文件与权限结果 | ComposeView 手动接入 Activity，增加生命周期处理 |
| androidx.compose:compose-bom 2024.12.01 | Apache-2.0 | 统一下列 Compose 组件版本，BOM 自身不提供控件 | 逐项固定版本并自查兼容性 |
| androidx.compose.runtime:runtime、androidx.compose.ui:ui、androidx.compose.foundation:foundation 1.7.6 | Apache-2.0 | 状态、布局、Canvas、手势和可访问性 | 同系列换 BOM，或手工实现部分交互 |
| androidx.compose.material3:material3 1.3.1 | Apache-2.0 | M3 主题、导航和任务面板 | 换兼容 M3 版本，保留指定设计体系 |
| androidx.navigation:navigation-compose 2.8.5 | Apache-2.0 | 路由、返回栈及共享会话作用域 | 手写路由状态和返回栈恢复 |
| androidx.lifecycle:lifecycle-viewmodel-compose、lifecycle-runtime-compose 2.8.7 | Apache-2.0 | 获取 ViewModel、随生命周期收集状态 | 手工管理状态持有者及订阅 |
| [kotlinx-coroutines-core、kotlinx-coroutines-android](https://github.com/Kotlin/kotlinx.coroutines) 1.10.2 | Apache-2.0 | 作业取消、StateFlow 和主线程调度，限应用模块 | Executor、Handler 和手动取消令牌 |
| junit:junit 4.13.2，仅 JVM 测试 | [EPL-1.0](https://www.eclipse.org/legal/epl-v10.html) | 混音、时间轴、格式与历史单测 | kotlin.test 配合兼容测试运行器 |

JDK、SDK、Build Tools 为本机工具，未加入应用运行时。平台媒体 API 不额外引入第三方音频库。保留 [上游 MIT 版权](../LICENSE) 和 [第三方声明](../THIRD_PARTY_NOTICES.md)。实际随 APK 分发的组件另列清单，避免把上游 Web 捆绑库误记为 Android 依赖。

## 7. 交付与验证路线

下表覆盖全部审计编号。编号对应功能组，列出的阶段表示计划处理或评估的时间。未通过验证的项目应在验收报告中单列。

| 阶段 | 审计编号 | 交付和验证 |
| --- | --- | --- |
| 2 | E08 | 工程骨架、M3 明暗主题、三个顶层目的地、关于与版权。运行 assembleDebug，记录实际结果。离线资源随应用提供。 |
| 3 | E01、E02、M05、M06 | 本地导入、播放、暂停、跳转、双轨叠加。JVM 验证块边界、空项目、声像、静音独奏、源偏移和混音样例。设备验证解码、焦点与输出。补评估 URL、示例和 AIFF 兼容路径。 |
| 4 | E03、E04、E05、M01、M02、M03、S01 | 波形、选区、多轨编辑、标记、撤销和草稿。验证缩放锚点、端点吸附、分割后连续性、历史恢复、重开草稿和旋转。 |
| 5 | E06、E07、F01、F02、F03、F04、F05、M04、R01、S02、S03、S04 | 效果试听与提交、分析工具、标签、录音、工程交换与导出。测试录音中断、取消、读回与往返。自动化入口、降噪、MP3 和工程兼容性需单独给结论。 |
| 6 | 全部 | 对照上表逐项标记已通过、失败、未测或缺失。记录设备、系统、构建版本、内存、首次出声、跳转延迟、欠载数与导出耗时。列出剩余差距和发布条件。 |

**建议性能验证**　以 48 kHz 双声道、4 条轨、连续播放 10 分钟为首个真机用例。预缓冲结束后目标为无新增欠载，预读命中时跳转到恢复输出的第 95 百分位耗时低于 150 ms。另测一小时素材的峰值内存和磁盘用量。上述为拟测目标，尚无实测数据。首要比较依据为相同设备、素材和输出路由下的重复结果。
