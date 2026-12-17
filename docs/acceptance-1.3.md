# AudioMass Android 1.3.0 验收

2026-12-17 · versionCode 4 · Android 8.0 及以上 · [中文说明](../../README.md) · [English](../../README.en.md)

## 能力对照

参考 [开发者的免费功能与 Pro 标注](https://sbaud.io/waveeditor-for-android-audio-editor-recorder/)、[商店功能说明](https://play.google.com/store/apps/details?id=io.sbaud.wavstudio)及 [1.134 版本记录](https://apkpure.net/waveeditor-record-edit-audio/io.sbaud.wavstudio/versions)。公开说明没有提供 1.134 的逐项免费权限表。本次未在同一设备上与该版做逐项对测。AudioMass 沿用自己的包名和工程格式。

| 工作 | 在 AudioMass 中的入口 | 范围 |
| --- | --- | --- |
| 浏览、试听和转换 | 项目 → 浏览文件夹与试听、格式转换、导入裸 PCM | 用户在系统选择器授权目录。浏览器支持子目录、搜索和分页，试听需要先解码。保存调用系统文档选择器。 |
| 录音 | 项目或编辑页 → 录音 | 独立草稿或录入工程，支持输入选择、暂停、增益与立体声。仅前台录音，录音设备须由 Android 暴露。 |
| 时间线和单点编辑 | 编辑或多轨 → 剪辑 → 采样点 | 以 48 kHz 工程帧为单位，支持单帧选择、左右值改写、撤销和重做。改写会生成片段副本。 |
| 波形、测量和监听 | 更多 → 实时频谱或电平频谱 | FFT、频谱图、示波器、矢量示波器、相位相关度、峰值和响度。旧草稿的低分辨率峰值缓存仍显示合并幅度，放大后可读左右原始波形。 |
| 处理与混音 | 效果、混音、剪辑 → 插入静音 | 36 项效果，含声道矩阵、增益、门限、归一化、均衡、颗粒重叠变速、淡入淡出、倒放和极性反转。按格式选择导出采样率。 |
| 工程与交付 | 项目 → 保存草稿，导出 → AMSS 或音频 | 不能直接打开 WaveEditor 私有工程。建议交换无损音频或逐轨导出后重建工程。 |

## 验证结果

- 47 项 JVM 测试通过。新增覆盖单帧写入和源文件隔离、采样率转换的截止频率和时长、反相信号、声道矩阵、跨块乒乓延迟。
- Android 35 x86_64 模拟器从 1.2.0 覆盖安装成功。确认旧草稿列表、示例加载、采样点数值及归零应用、实时分析菜单、独立录音、退出前台结束录音并进入导出窗口。模拟器无物理音频输入，未评估录音音质。
- 设备测试对 WAV、FLAC、M4A、MP3、AIFF、OGG Vorbis、Opus、PCM、CAF、AU、W64 各测单声道和立体声。用 440 Hz 和 880 Hz 测试声道电平与串音。22 组 1 秒样本最终均读回 48,000 帧。AAC 编码在末尾补齐一个不完整的访问单元，并通过容器时间戳标记实际长度。
- 另用 FFmpeg 生成 17 个 440 Hz 样本，覆盖 3GP、AMR、AAC、M4A、MP4、AIFF、AU、CAF、以 ALAC 编码的 CAF、FLAC、MP3、OGG、Opus、IRCAM SF、VOC、W64、WAV，导入时长与过零频率检查通过。外部压缩文件可能包含编码延迟或填充，时长测试容许 5,000 帧以内的偏差。
- Release、lintVitalRelease、APK v2 签名验证、16 KiB zipalign 检查通过。APK 包含 arm64-v8a、armeabi-v7a、x86、x86_64。证书 SHA-256 与 1.2.0 一致，为 436a0ebb34b460528a032158caa8a2dcf911629150f76357e277994eec0f78a1。

## 复测

先按[原生库构建说明](native.md)准备环境和签名变量。在项目子目录执行以下命令。外部测试样本需要带 AMR-NB 编码器的 FFmpeg。可省略第一条和 fixtureDir 参数，仅测应用自身格式往返。测试 APK 与发布 APK 分开生成。

```powershell
./tools/prepare-fixtures.ps1
gradle :audio-core:test :app:deliverApk :app:assembleReleaseAndroidTest -PtestRelease -PfixtureDir=D:/AndroidDevelopment/AudioMass-fixtures
adb -e install -r app/build/outputs/apk/release/app-release.apk
adb -e install -r -t app/build/outputs/apk/androidTest/release/app-release-androidTest.apk
adb -e shell am instrument -w io.github.enoogo.audiomass.test/io.github.enoogo.audiomass.CodecCheck
```

## 使用边界

高于 48 kHz 的导出不会恢复导入时丢失的高频内容。工作副本为双声道浮点，尚无多于两声道的文件处理。M4A 与部分视频导入取决于系统编解码器。未核实所有历史格式、资源分支文件、USB 声卡、长录音、大于 4 GiB 文件及各厂商设备的表现。导入裸 PCM 时应选择匹配的位深和字节序。保存重要工程前请保留原文件。
