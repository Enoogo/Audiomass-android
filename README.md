# AudioMass Android

基于 [AudioMass](https://github.com/pkalogiros/audiomass) 功能设计的原生 Android 音频编辑器。界面采用 Kotlin、Jetpack Compose 和 Material 3。适用于 Android 8.0 及以上。

[下载安装包](https://github.com/Enoogo/Audiomass-android/releases/tag/v1.0.0) · [项目源码](Audiomass-android-1.0.0/) · [验收报告](Audiomass-android-1.0.0/docs/acceptance.md)

## 快速开始

1. 在“项目”中打开本地音频，或点“加入双轨示例”生成两条 8 秒音轨。
2. 在“编辑”或“多轨”中轻触波形定位，拖动选择范围，双击选择整个片段。切换到“平移”后双指缩放，切换到“移动”后拖动片段。
3. 向下滚动查看片段操作和混音参数。可以分割、复制粘贴、剪切、调整声像和音量，也可以在同轨重叠片段上应用交叉淡化。
4. 在效果器中试听选段，确认后应用。录音会从当前指针位置开始。设置待录轨时录入该轨，否则创建新轨。
5. 导出 WAV，或根据设备编码能力选择 FLAC、M4A 和 MP3。选区生效时可选择仅导出选区。保存为 AMSS 可保留多轨素材及主要编排信息。

**请主动保存**。本地草稿保存在应用私有目录，清除应用数据或卸载会移除草稿。重要素材请保留原件，并在卸载前导出工程。48 kHz 双声道浮点工作副本每小时约占 1.29 GiB，删除草稿不会立即回收共享素材。

## 开发与构建

使用 JDK 17、Gradle 8.13、Android SDK 35、Build Tools 35.0.0。设置 JAVA_HOME 和 ANDROID_HOME 后，在版本目录执行以下命令。仓库使用系统 Gradle。

```sh
cd Audiomass-android-1.0.0
gradle :audio-core:test assembleDebug
```

发布构建使用本地 PKCS12 签名库，别名为 audiomass。通过环境变量 AUDIOMASS_STORE 和 AUDIOMASS_PASSWORD 分别指定签名库路径和口令，执行 `gradle :app:deliverApk -PdeliveryDir=<输出目录>`。私钥和口令不随仓库分发。

## 范围与许可

当前版本覆盖本地剪辑、录音、多轨、20 种片段处理和文件导出。MP3 编码取决于设备。AMSS v1 支持核心字段，尚未验证与所有 Web 工程互通。完整差距见[验收报告](Audiomass-android-1.0.0/docs/acceptance.md)。

- [上游审计](Audiomass-android-1.0.0/docs/audit.md)与[Android 架构和依赖](Audiomass-android-1.0.0/docs/architecture.md)
- [AudioMass MIT 许可与版权](Audiomass-android-1.0.0/LICENSE) · Copyright (c) 2018-present Pantelis Kalogiros
- [上游第三方声明](Audiomass-android-1.0.0/THIRD_PARTY_NOTICES.md)及[Android 组件许可](Audiomass-android-1.0.0/NOTICE.md)
