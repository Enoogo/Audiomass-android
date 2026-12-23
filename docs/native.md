# 1.6.0 原生库与重新构建

Android 界面、会话、音轨模型和渲染引擎使用 Kotlin。文件编解码和人声降噪使用 JNI。以下链接与 tools/prepare-native.ps1 一致。

| 组件 | 来源与许可证 | 采用理由 | 替代方案 |
| --- | --- | --- | --- |
| LAME | [lameproject/lame 1f5cc94](https://github.com/lameproject/lame/tree/1f5cc9487284d5950343aa5d4f70de433468070a) · [GNU Library GPL v2](https://github.com/lameproject/lame/blob/1f5cc9487284d5950343aa5d4f70de433468070a/COPYING) | 不依赖设备是否提供 MP3 编码器。单独构建为 libmp3lame.so，未修改上游源文件。 | 只使用 MediaCodec 会在部分设备上失去 MP3 导出。 |
| RNNoise | [xiph/rnnoise v0.1.1](https://github.com/xiph/rnnoise/tree/6cbfd53eb348a8d394e0757b4025c6ded34eb2b6) · [BSD-3-Clause](https://github.com/xiph/rnnoise/blob/6cbfd53eb348a8d394e0757b4025c6ded34eb2b6/COPYING) | 使用此版本随附的 rnn_data.c 在本地处理 48 kHz 语音，补偿一帧分析延迟。 | 使用噪声门，无法达到相同的语音分离效果。 |
| [Signalsmith Stretch 1.4.0](https://github.com/Signalsmith-Audio/signalsmith-stretch/tree/a670068d9aeb64913331d5cc29337b19a457a7df) 与 [Linear 0.6.6](https://github.com/Signalsmith-Audio/linear/tree/7bb1c8f36794d6980080ce817c91f8da8fe56a66) | 两者为 MIT，完整许可放在 APK 资源中 | C++17 头文件，用于保时长移调、频谱伸缩、共振峰和校正后的重合成，状态由单次渲染持有 | 原有的时域颗粒伸缩仍能单独使用 |
| Android NDK 28.2.13676358 与 CMake 3.22.1 | [Android SDK 条款](https://developer.android.com/studio/terms)及工具所附许可，[CMake BSD-3-Clause](https://cmake.org/licensing/) | 编译和链接 C 实现，仅用于开发环境。 | ndk-build 可替代 CMake。纯 Kotlin 编码和降噪需另选实现。 |

LAME 主页为 [lame.sourceforge.io](https://lame.sourceforge.io/)。库版权与许可文本随 APK 提供，见“关于”。APK 使用动态链接的 libmp3lame.so，允许为自身使用修改及为调试这些修改进行逆向工程。应用源代码、CMake 配置和 JNI 桥接文件均在版本标签下公开，便于替换、调试及重新链接。

## 构建步骤

1. 使用 JDK 17、Gradle 8.13、Android SDK 35 和 Build Tools 35.0.0。通过 SDK Manager 安装 `ndk;28.2.13676358` 及 `cmake;3.22.1`。设置对应的 JAVA_HOME、ANDROID_HOME。
2. 在版本目录用 PowerShell 运行 `./tools/prepare-native.ps1 -native D:/AndroidDevelopment/AudioMass-native`。该脚本用 Git 获取固定提交，LAME 和 RNNoise 采用稀疏检出。也可以将 Release 的九个源码包解压到该目录，各子目录名为 lame、rnnoise、sndfile-current、ogg、vorbis、opus、flac、signalsmith-stretch、linear。
3. 如需替换 LAME，在该目录修改或放入兼容的 LAME 源文件，保留 include/lame.h 和 libmp3lame 目录。CMake 配置与 config.h 在 app/src/main/cpp 中。
4. 运行 `gradle :audio-core:test assembleDebug -PaudioDeps=D:/AndroidDevelopment/AudioMass-native`。其他操作系统也可通过 audioDeps 指定自己的绝对路径。需要重新链接时可先执行 Gradle clean。
5. 通过自己的签名安装自编译版本。若设备已有不同签名的应用，先导出工程备份，或改用不同的 applicationId。官方 APK 的私钥不参与源码分发。

## 文件格式库

[libsndfile](https://github.com/libsndfile/libsndfile/tree/9d22c2a71d06a2d23c6c2e1bf55a4b806368f25a) 以 LGPL-2.1-or-later 分发。独立的 libsndfile.so 动态链接到 JNI 层。允许为自身使用修改、替换库，并为调试这些修改进行逆向工程。替换 sndfile-current 中的兼容源文件后，使用上述步骤重新链接。Android 交叉编译配置见 app/src/main/cpp/formats.cmake，未修改上游源文件。

libsndfile.so 内含 [libogg](https://github.com/xiph/ogg/tree/be05b13e98b048f0b5a0f5fa8ce514d56db5f822)、[Vorbis](https://github.com/xiph/vorbis/tree/0657aee69dec8508a0011f47f3b69d7538e9d262)、[Opus](https://github.com/xiph/opus/tree/22244de5a79bd1d6d623c32e72bf1954b56235be) 和 [libFLAC](https://github.com/xiph/flac/tree/1507800de4b70e21be71f38caa0d9079d0bc6e45)。各库的许可及声明随 APK 分发。导入优先探测文件头，其次使用系统解复用和解码组件。


## 图标

[Material Symbols Rounded](https://github.com/google/material-design-icons/tree/master/variablefont) 使用 Apache 2.0。仓库已经包含本应用选用的矢量路径，Android 构建不需要下载字体。重新生成时，把对应版本的可变字体和码点表放到同一个工作目录并分别命名为 `rounded.ttf` 和 `rounded.codepoints`。运行 `python tools/symbols.py D:/AndroidDevelopment/AudioMass-lab`。脚本用 fontTools 读取默认轴值，翻转坐标轴并转换为 960 单位的 Android VectorDrawable，校验两个输入文件的 SHA-256。启动图标使用 graphic_eq 的轮廓和应用的配色。工具只在生成资源时使用。

## 互操作复测

使用固定上游源码 `21f5ee1362a47be6f0dbe6e4969a15e43d21b044`。将环境变量 `AUDIOMASS_WEB_CODEC` 设为本机可信副本的 `src/amss-format.js` 绝对路径，确保 Node.js 在 PATH 中，再执行 `gradle :audio-core:test --rerun-tasks`。未设变量时只跑 Kotlin 自往返。该测试将执行指定的 JavaScript 文件，请使用已核对的上游提交。
