# AudioMass Android

基于 [AudioMass](https://github.com/pkalogiros/audiomass) 功能设计的原生 Android 音频编辑器。界面采用 Kotlin、Jetpack Compose 和 Material 3。适用于 Android 8.0 及以上。

[下载 1.3.0 APK](https://github.com/Enoogo/Audiomass-android/releases/download/v1.3.0/AudioMass-Android-1.3.0.apk) · [更新记录](https://github.com/Enoogo/Audiomass-android/releases/tag/v1.3.0) · [项目源码](Audiomass-android-1.0.0/) · [验收报告](Audiomass-android-1.0.0/docs/acceptance-1.3.md)

[English guide](README.en.md)

## 1.3.0 新功能

- **文件与格式转换**。在项目页选择文件夹，搜索、试听、打开或转换文件。单文件转换保留当前工程。支持 WAV、AIFF、FLAC、MP3、OGG Vorbis、Opus、裸 PCM、AU、CAF 和 W64 导出，M4A 依赖设备编码器。可按格式选择输出采样率。导入裸 PCM 时请指定原始采样率、位深、声道和字节序。
- **两种录音方式**。项目页默认独立录音，结束时自动保存独立草稿并提示导出。编辑和多轨页默认录入当前工程。可选择系统提供的 USB 输入、通道与增益，录音中可暂停。保持应用在前台，切到后台会停止并保留本次录音。
- **逐帧编辑**。点选片段后进入“剪辑 → 采样点”，按工程帧号或点击邻近点定位。可修正左右采样值，或选中这一帧执行其他剪辑。编辑修改工作副本，可撤销。单点改写会复制当前片段，请留出磁盘空间。
- **实时分析**。在“更多 → 实时频谱”选择频谱、频谱图、示波器或矢量示波器。支持线性及对数频率轴、左右声道单独分析、平滑、峰值保持和冻结。可在“更多”切换紧凑视图与左右声道分色。
- **音效**。加入合唱、乒乓延迟、去直流偏移、声道矩阵和中侧声道预设。参数均衡新增带通和带阻，保调变速可调颗粒时长。

## 使用提示

- 点右上角语言菜单即可选择简体中文、English 或跟随系统。已输入的片段名、文件名、草稿名和预设名始终保留原文。
- 用系统文件选择器多选文件。“导入新轨”将每个文件放在独立音轨，“追加到轨尾”按选择器返回顺序依次拼接。
- 长按片段打开剪辑面板。选择“打开片段”可跳转到编辑页并放大目标片段。返回多轨页可继续编排。
- 在混音器里播放时可直接调整推子、声像、静音或独奏，并在面板内撤销。选择“更多”中的“实时频谱”可在播放时切换频率分布和频谱图。
- 压缩器支持阈值、压缩比、拐点、启动与释放时间。延迟支持反馈和湿声比例，混响支持时长和高频衰减。增益包络和变速变调支持添加控制点。

## 快速开始

1. 在“项目”打开本地音频、导入 HTTPS 直链，或点“双轨示例”生成两条 8 秒音轨。也可从文件管理器把音频分享至 AudioMass。
2. 轻触波形定位，拖动选择范围，双击选择片段。拖动选区边界可微调。切换“平移”后双指缩放，“移动”模式可跨轨拖动片段。
3. 用底部“剪辑”分割、剪贴或对同轨重叠片段做交叉淡化。“混音”集中调节主音量、各轨声像与音量。要在指定轨道录音，先点“待录”，再点底部“录音”。
4. 在“效果”选取 36 种处理中的一项，试听并保存预设。“更多”可查看电平、响度和频谱，估算 BPM，使用节拍器、吸附与标记。
5. 导出 WAV 或内置 LAME 编码的 MP3。也可选择无损 FLAC 等格式。选区生效时可仅导出选区。用 AMSS 保存多轨工程。回到“项目”可分享刚导出的文件，或通过 ID3 工具另存带标签与封面的 MP3 副本。

**请主动保存**。本地草稿保存在应用私有目录，清除应用数据或卸载会移除草稿。重要素材请保留原件，并在卸载前导出工程。48 kHz 双声道浮点工作副本每小时约占 1.29 GiB，删除草稿不会立即回收共享素材。

## 开发与构建

版本目录沿用初始名称。使用 JDK 17、Gradle 8.13、Android SDK 35、Build Tools 35.0.0、NDK 28.2.13676358 和 CMake 3.22.1。设置 JAVA_HOME 和 ANDROID_HOME 后，在 PowerShell 执行以下命令。仓库使用系统 Gradle。其他平台可以参考[原生库构建说明](Audiomass-android-1.0.0/docs/native.md)。

```powershell
cd Audiomass-android-1.0.0
./tools/prepare-native.ps1
gradle :audio-core:test assembleDebug
```

发布构建使用本地 PKCS12 签名库，别名为 audiomass。通过环境变量 AUDIOMASS_STORE 和 AUDIOMASS_PASSWORD 分别指定签名库路径和口令，执行 `gradle :app:deliverApk -PdeliveryDir=<输出目录>`。私钥和口令不随仓库分发。

## 范围与许可

当前版本覆盖全部 24 个上游审计功能组的主要操作。部分算法、交互和工程字段仍有差异，见[验收报告](Audiomass-android-1.0.0/docs/acceptance-1.3.md)。

原生库包含 LAME、RNNoise、libsndfile、libogg、Vorbis、Opus 和 FLAC。对应版本的源码包及许可证随 Release 提供。应用默认在本地处理文件，从 HTTPS 网址或系统云盘导入文件可能需要网络。

- [上游审计](Audiomass-android-1.0.0/docs/audit.md)与[Android 架构和依赖](Audiomass-android-1.0.0/docs/architecture.md)
- [AudioMass MIT 许可与版权](Audiomass-android-1.0.0/LICENSE) · Copyright (c) 2018-present Pantelis Kalogiros
- [上游第三方声明](Audiomass-android-1.0.0/THIRD_PARTY_NOTICES.md)及[Android 组件许可](Audiomass-android-1.0.0/NOTICE.md)
