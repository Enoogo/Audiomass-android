# AudioMass Android

基于 [AudioMass](https://github.com/pkalogiros/audiomass) 功能设计的原生 Android 音频编辑器。界面采用 Kotlin、Jetpack Compose 和 Material 3。适用于 Android 8.0 及以上。

[下载 1.2.0 APK](https://github.com/Enoogo/Audiomass-android/releases/download/v1.2.0/AudioMass-Android-1.2.0.apk) · [更新记录](https://github.com/Enoogo/Audiomass-android/releases/tag/v1.2.0) · [项目源码](Audiomass-android-1.0.0/) · [验收报告](Audiomass-android-1.0.0/docs/acceptance-1.2.md)

[English guide](README.en.md)

## 1.2.0 使用提示

- 点右上角语言菜单即可选择简体中文、English 或跟随系统。已输入的片段名、文件名、草稿名和预设名始终保留原文。
- 用系统文件选择器多选文件。“导入新轨”将每个文件放在独立音轨，“追加到轨尾”按选择器返回顺序依次拼接。
- 长按片段打开剪辑面板。选择“打开片段”可跳转到编辑页并放大目标片段。返回多轨页可继续编排。
- 在混音器里播放时可直接调整推子、声像、静音或独奏，并在面板内撤销。选择“更多”中的“实时频谱”可在播放时切换频率分布和频谱图。
- 压缩器支持阈值、压缩比、拐点、启动与释放时间。延迟支持反馈和湿声比例，混响支持时长和高频衰减。增益包络和变速变调支持添加控制点。

## 快速开始

1. 在“项目”打开本地音频、导入 HTTPS 直链，或点“双轨示例”生成两条 8 秒音轨。也可从文件管理器把音频分享至 AudioMass。
2. 轻触波形定位，拖动选择范围，双击选择片段。拖动选区边界可微调。切换“平移”后双指缩放，“移动”模式可跨轨拖动片段。
3. 用底部“剪辑”分割、剪贴或对同轨重叠片段做交叉淡化。“混音”集中调节主音量、各轨声像与音量。要在指定轨道录音，先点“待录”，再点底部“录音”。
4. 在“效果”选取 32 种处理中的一项，试听并保存预设。“更多”可查看电平、响度和频谱，估算 BPM，使用节拍器、吸附与标记。
5. 导出 WAV 或内置 LAME 编码的 MP3。FLAC 和 M4A 按设备可用性显示。选区生效时可仅导出选区。用 AMSS 保存多轨工程。回到“项目”可分享刚导出的文件，或通过 ID3 工具另存带标签与封面的 MP3 副本。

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

当前版本覆盖全部 24 个上游审计功能组的主要操作。部分算法、交互和工程字段仍有差异，见[验收报告](Audiomass-android-1.0.0/docs/acceptance-1.2.md)。

新增依赖为 [LAME](https://lame.sourceforge.io/) 与 [RNNoise](https://github.com/xiph/rnnoise)。对应版本的源码包及许可证随 Release 提供。应用默认在本地处理文件，只有主动从 HTTPS 网址导入时才下载指定内容。

- [上游审计](Audiomass-android-1.0.0/docs/audit.md)与[Android 架构和依赖](Audiomass-android-1.0.0/docs/architecture.md)
- [AudioMass MIT 许可与版权](Audiomass-android-1.0.0/LICENSE) · Copyright (c) 2018-present Pantelis Kalogiros
- [上游第三方声明](Audiomass-android-1.0.0/THIRD_PARTY_NOTICES.md)及[Android 组件许可](Audiomass-android-1.0.0/NOTICE.md)
